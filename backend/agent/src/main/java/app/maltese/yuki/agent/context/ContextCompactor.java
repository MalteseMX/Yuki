package app.maltese.yuki.agent.context;

import app.maltese.yuki.common.text.TokenEstimator;
import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.CoreMemoryDelta;
import app.maltese.yuki.domain.agent.CoreMemoryDeltaProvider;
import app.maltese.yuki.domain.agent.NewContextCheckpoint;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.llm.LlmRequest;
import app.maltese.yuki.domain.llm.LlmResponse;
import app.maltese.yuki.domain.llm.LlmStreamListener;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.PlatformLimits;
import app.maltese.yuki.domain.shared.ReasoningEffort;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Synchronous 80%-threshold context compaction for the Agent Loop.
 *
 * <p>Enforces Platform Invariants #2 and #3:
 * <ul>
 *   <li>Triggers automatically at 80% of max input tokens (or when forced).</li>
 *   <li>Retains roughly the latest 25% of token budget without ever splitting a
 *       {@code function_call}/{@code function_call_output} pair.</li>
 *   <li>Skips opaque encrypted reasoning content when building the plaintext summary prompt.</li>
 *   <li>Persists a new {@code context_checkpoints} row, copies retained items into {@code epoch + 1},
 *       and optimistically advances {@code assistants.current_epoch}.</li>
 * </ul>
 */
public final class ContextCompactor {

    private static final double DEFAULT_RETAIN_RATIO = 0.25;
    private static final int COMPACT_MAX_OUTPUT_TOKENS = 4096;
    private static final String COMPACT_INSTRUCTIONS = """
            You are a precise conversation context compactor.
            Summarize the earlier portion of this conversation into concise, high-signal Markdown.
            Preserve:
            1. User goals, explicit constraints, decisions, and unresolved questions.
            2. Key facts, workspace file paths, tool findings, and error resolutions.
            3. Exact identifiers, URLs, numbers, and next steps needed to continue seamlessly.
            Omit filler, raw boilerplate, and redundant retries.
            """;

    private final LlmClient llmClient;
    private final ContextRepository contextRepository;
    private final AssistantRepository assistantRepository;
    private final CoreMemoryDeltaProvider coreMemoryDeltaProvider;
    private final ContextItemCodec codec;
    private final SystemSettingsRepository systemSettingsRepository;

    public ContextCompactor(
            LlmClient llmClient,
            ContextRepository contextRepository,
            AssistantRepository assistantRepository,
            CoreMemoryDeltaProvider coreMemoryDeltaProvider,
            ContextItemCodec codec) {
        this(llmClient, contextRepository, assistantRepository, coreMemoryDeltaProvider, codec, null);
    }

    public ContextCompactor(
            LlmClient llmClient,
            ContextRepository contextRepository,
            AssistantRepository assistantRepository,
            CoreMemoryDeltaProvider coreMemoryDeltaProvider,
            ContextItemCodec codec,
            SystemSettingsRepository systemSettingsRepository) {
        this.llmClient = DomainPreconditions.requireNonNull(llmClient, "llmClient");
        this.contextRepository = DomainPreconditions.requireNonNull(contextRepository, "contextRepository");
        this.assistantRepository = DomainPreconditions.requireNonNull(assistantRepository, "assistantRepository");
        this.coreMemoryDeltaProvider = coreMemoryDeltaProvider == null
                ? CoreMemoryDeltaProvider.empty()
                : coreMemoryDeltaProvider;
        this.codec = codec == null ? new ContextItemCodec(null) : codec;
        this.systemSettingsRepository = systemSettingsRepository;
    }

    public Optional<CompactionResult> compactIfNeeded(
            Assistant assistant,
            AssembledContext assembled,
            UUID runId,
            int stepNo,
            int maxInputTokens,
            double compactRatio,
            boolean force) {
        DomainPreconditions.requireNonNull(assistant, "assistant");
        DomainPreconditions.requireNonNull(assembled, "assembled");

        if (!force && !PlatformLimits.shouldCompact(assembled.estimatedTokens(), maxInputTokens, compactRatio)) {
            return Optional.empty();
        }
        List<ContextItem> items = assembled.persistedItems();
        if (items.isEmpty()) {
            return Optional.empty();
        }

        int splitIndex = findSafeSplitIndex(items, assembled.estimatedTokens(), DEFAULT_RETAIN_RATIO);
        if (splitIndex <= 0) {
            return Optional.empty();
        }

        List<ContextItem> toSummarize = items.subList(0, splitIndex);
        List<ContextItem> toRetain = items.subList(splitIndex, items.size());

        String summaryPrompt = buildSummaryTranscript(assembled.checkpoint(), toSummarize);
        String summaryText = requestSummary(assistant, runId, stepNo, summaryPrompt);
        int summaryTokens = TokenEstimator.estimateText(summaryText);

        Optional<CoreMemoryDelta> baselineOpt = coreMemoryDeltaProvider.loadDelta(
                assistant.userId(), assistant.id(), 0L);
        String coreSnapshot = baselineOpt.map(CoreMemoryDelta::renderedText).orElse("");
        long baselineCoreRev = baselineOpt.map(CoreMemoryDelta::toRev).orElse(assistant.coreMemoryRev());

        int oldEpoch = assistant.currentEpoch();
        int newEpoch = oldEpoch + 1;
        long coversUntilItemId = toSummarize.get(toSummarize.size() - 1).id();

        NewContextCheckpoint checkpoint = new NewContextCheckpoint(
                assistant.userId(),
                assistant.id(),
                newEpoch,
                summaryText,
                coreSnapshot,
                baselineCoreRev,
                coversUntilItemId,
                assistant.lastSeq(),
                summaryTokens);

        List<NewContextItem> copied = new ArrayList<>(toRetain.size());
        int retainedTokens = 0;
        for (ContextItem item : toRetain) {
            // Drop expired SYSTEM_REMINDER blocks when starting a fresh epoch (new checkpoint carries core baseline).
            if (item.itemType() == ContextItemType.SYSTEM_REMINDER) {
                continue;
            }
            copied.add(new NewContextItem(
                    item.userId(),
                    item.assistantId(),
                    item.runId(),
                    newEpoch,
                    item.stepNo(),
                    item.itemType(),
                    item.refMessageId(),
                    null,
                    item.payloadJson(),
                    item.searchText(),
                    item.tokenCount()));
            retainedTokens += item.tokenCount();
        }

        if (contextRepository.supportsAtomicCompaction()) {
            boolean committed = contextRepository.commitCompaction(
                    assistant.userId(), assistant.id(), oldEpoch, checkpoint, copied);
            if (!committed) {
                return Optional.empty();
            }
        } else {
            // Advance epoch optimistically BEFORE persisting newEpoch rows so concurrent failure leaves zero orphan rows.
            boolean advanced = assistantRepository.advanceEpoch(
                    assistant.userId(), assistant.id(), oldEpoch, newEpoch);
            if (!advanced) {
                return Optional.empty();
            }
            contextRepository.saveCheckpoint(checkpoint);
            if (!copied.isEmpty()) {
                contextRepository.appendItems(copied);
            }
        }

        return Optional.of(new CompactionResult(
                oldEpoch,
                newEpoch,
                toSummarize.size(),
                copied.size(),
                summaryText,
                summaryTokens + retainedTokens));
    }

    /**
     * Finds the largest safe split index {@code k} in {@code [0, items.size()]} such that:
     * <ul>
     *   <li>{@code items[0..k)} are summarized and {@code items[k..n)} are retained verbatim.</li>
     *   <li>Retained tail covers at least {@code retainRatio} of total tokens (when possible).</li>
     *   <li>No {@code function_call} in {@code [0..k)} has its matching {@code function_call_output}
     *       in {@code [k..n)}, and no {@code function_call_output} in {@code [k..n)} depends on a
     *       {@code function_call} in {@code [0..k)}.</li>
     *   <li>Retained tail never starts mid-tool-turn on an orphaned {@code function_call_output}.</li>
     * </ul>
     */
    int findSafeSplitIndex(List<ContextItem> items, int totalTokens, double retainRatio) {
        int n = items.size();
        if (n <= 1) {
            return 0;
        }
        int targetRetainTokens = Math.max(1, (int) Math.ceil(totalTokens * retainRatio));

        // Walk backward from the end until retained tokens reach targetRetainTokens.
        int candidate = n;
        int retained = 0;
        while (candidate > 0 && retained < targetRetainTokens) {
            candidate--;
            retained += Math.max(1, items.get(candidate).tokenCount());
        }
        if (candidate <= 0) {
            // Even if one huge item at the tail exceeds 25%, try summarizing everything before the last item.
            candidate = n - 1;
        }

        // Map each function_call call_id -> earliest index.
        Map<String, Integer> callIndexById = new HashMap<>();
        List<LlmInputItem> decoded = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            LlmInputItem llmItem = codec.decode(items.get(i).payloadJson());
            decoded.add(llmItem);
            if (items.get(i).itemType() == ContextItemType.FUNCTION_CALL
                    && llmItem.callId() != null && !llmItem.callId().isBlank()) {
                callIndexById.putIfAbsent(llmItem.callId(), i);
            }
        }

        // Pull candidate backward until the boundary [candidate..n) is closed under function_call pairs
        // and does not sever a preceding reasoning block from its assistant/tool action.
        boolean changed = true;
        while (changed && candidate > 0) {
            changed = false;
            Set<String> outputCallIdsInTail = new HashSet<>();
            for (int i = candidate; i < n; i++) {
                if (items.get(i).itemType() == ContextItemType.FUNCTION_CALL_OUTPUT) {
                    String callId = decoded.get(i).callId();
                    if (callId != null && !callId.isBlank()) {
                        outputCallIdsInTail.add(callId);
                    }
                }
            }
            for (String callId : outputCallIdsInTail) {
                Integer callIdx = callIndexById.get(callId);
                if (callIdx != null && callIdx < candidate) {
                    candidate = callIdx;
                    changed = true;
                }
            }
            // Do not start retained tail on an orphaned function_call_output.
            while (candidate > 0 && items.get(candidate).itemType() == ContextItemType.FUNCTION_CALL_OUTPUT) {
                candidate--;
                changed = true;
            }
            // Keep immediately preceding reasoning block with its function_call / assistant_message.
            if (candidate > 0
                    && items.get(candidate - 1).itemType() == ContextItemType.REASONING
                    && (items.get(candidate).itemType() == ContextItemType.FUNCTION_CALL
                    || items.get(candidate).itemType() == ContextItemType.ASSISTANT_MESSAGE)) {
                candidate--;
                changed = true;
            }
        }
        return candidate;
    }

    String buildSummaryTranscript(ContextCheckpoint previousCheckpoint, List<ContextItem> items) {
        StringBuilder sb = new StringBuilder();
        if (previousCheckpoint != null && !previousCheckpoint.summaryText().isBlank()) {
            sb.append("## Prior Summary (Epoch ").append(previousCheckpoint.epoch()).append(")\n");
            sb.append(previousCheckpoint.summaryText().trim()).append("\n\n");
        }
        sb.append("## Earlier Turns to Compact\n");
        for (ContextItem item : items) {
            if (item.itemType() == ContextItemType.REASONING) {
                // Platform Invariant #2: skip opaque encrypted_content when producing plaintext summaries.
                continue;
            }
            LlmInputItem decoded = codec.decode(item.payloadJson());
            switch (item.itemType()) {
                case USER_MESSAGE -> sb.append("[User]: ").append(extractPlainText(decoded)).append('\n');
                case SYSTEM_REMINDER -> sb.append("[Reminder]: ").append(extractPlainText(decoded)).append('\n');
                case ASSISTANT_MESSAGE -> sb.append("[Assistant]: ").append(extractPlainText(decoded)).append('\n');
                case FUNCTION_CALL -> sb.append("[ToolCall ")
                        .append(decoded.name() == null ? "unknown" : decoded.name())
                        .append("]: ").append(truncate(decoded.arguments(), 500)).append('\n');
                case FUNCTION_CALL_OUTPUT -> sb.append("[ToolOutput ")
                        .append(decoded.callId() == null ? "" : decoded.callId())
                        .append("]: ").append(truncate(decoded.output(), 1000)).append('\n');
                case REASONING -> {
                }
            }
        }
        return sb.toString();
    }

    private String requestSummary(Assistant assistant, UUID runId, int stepNo, String transcript) {
        SystemSettings settings = systemSettingsRepository == null ? null : systemSettingsRepository.load();
        String compactModel = resolveCompactModel(assistant, settings);
        ReasoningEffort compactEffort = ReasoningEffort.parseOrDefault(
                settings == null ? null : settings.compactReasoningEffort(),
                ReasoningEffort.LOW);
        LlmRequest request = new LlmRequest(
                compactModel,
                COMPACT_INSTRUCTIONS,
                List.of(LlmInputItem.userText(transcript)),
                List.of(),
                COMPACT_MAX_OUTPUT_TOKENS,
                compactEffort,
                "compact:" + assistant.id() + ":" + assistant.currentEpoch(),
                false,
                assistant.userId(),
                assistant.id(),
                runId,
                stepNo,
                "compact",
                false,
                "compact:" + assistant.id() + ":" + assistant.currentEpoch() + ":" + stepNo);

        LlmResponse response = llmClient.streamResponse(request, LlmStreamListener.NOOP);
        StringBuilder out = new StringBuilder();
        for (LlmInputItem item : response.outputItems()) {
            if ("message".equals(item.type())) {
                for (LlmContentPart part : item.content()) {
                    if (part.text() != null && !part.text().isBlank()) {
                        if (!out.isEmpty()) {
                            out.append('\n');
                        }
                        out.append(part.text().trim());
                    }
                }
            }
        }
        if (!out.isEmpty()) {
            return out.toString();
        }
        return truncate(transcript, 2000);
    }

    private static String resolveCompactModel(Assistant assistant, SystemSettings settings) {
        if (settings != null) {
            if (settings.compactModel() != null && !settings.compactModel().isBlank()) {
                return settings.compactModel().trim();
            }
            if (settings.defaultModel() != null && !settings.defaultModel().isBlank()) {
                return settings.defaultModel().trim();
            }
        }
        return assistant.modelName();
    }

    private static String extractPlainText(LlmInputItem item) {
        StringBuilder sb = new StringBuilder();
        for (LlmContentPart part : item.content()) {
            if (part.text() != null && !part.text().isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append(' ');
                }
                sb.append(part.text().trim());
            } else if ("input_image".equals(part.type())) {
                if (!sb.isEmpty()) {
                    sb.append(' ');
                }
                sb.append("[image]");
            } else if ("input_file".equals(part.type())) {
                if (!sb.isEmpty()) {
                    sb.append(' ');
                }
                sb.append("[file]");
            } else if ("input_audio".equals(part.type())) {
                if (!sb.isEmpty()) {
                    sb.append(' ');
                }
                sb.append("[audio]");
            }
        }
        return sb.toString();
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        if (s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, maxLen) + "...(truncated)";
    }
}
