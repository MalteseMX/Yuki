package app.maltese.yuki.agent.context;

import app.maltese.yuki.common.crypto.TokenEstimator;
import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.MediaHydrator;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Step 1 of the 6-step Agent Loop: assembles the active L0 window from PostgreSQL,
 * replays {@code reasoning.encrypted_content} verbatim, and hydrates {@code input_image}
 * asset references into Base64 {@code data:image/...} URIs (Platform Invariants #2 and #4).
 */
public final class ContextAssembler {

    private final ContextRepository contextRepository;
    private final ContextItemCodec codec;
    private final MediaHydrator mediaHydrator;

    public ContextAssembler(
            ContextRepository contextRepository,
            ContextItemCodec codec,
            MediaHydrator mediaHydrator) {
        this.contextRepository = DomainPreconditions.requireNonNull(contextRepository, "contextRepository");
        this.codec = codec == null ? new ContextItemCodec(null) : codec;
        this.mediaHydrator = mediaHydrator == null ? MediaHydrator.empty() : mediaHydrator;
    }

    public AssembledContext assemble(UUID userId, UUID conversationId, int epoch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(conversationId, "conversationId");
        DomainPreconditions.requirePositive(epoch, "epoch");

        ContextCheckpoint checkpoint = contextRepository.findCheckpoint(conversationId, epoch).orElse(null);
        List<ContextItem> items = contextRepository.listEpochItems(conversationId, epoch);

        List<LlmInputItem> llmItems = new ArrayList<>(items.size() + 1);
        int estimatedTokens = 0;

        if (checkpoint != null) {
            String cpText = renderCheckpoint(checkpoint);
            if (!cpText.isBlank()) {
                llmItems.add(LlmInputItem.userText(cpText));
                estimatedTokens += checkpoint.tokenCount() > 0
                        ? checkpoint.tokenCount()
                        : TokenEstimator.estimateText(cpText);
            }
        }

        for (ContextItem item : items) {
            LlmInputItem decoded = codec.decode(item.payloadJson());
            LlmInputItem hydrated = hydrateItem(userId, decoded);
            llmItems.add(hydrated);
            estimatedTokens += item.tokenCount() > 0
                    ? item.tokenCount()
                    : TokenEstimator.estimateText(item.payloadJson());
        }

        return new AssembledContext(epoch, checkpoint, items, llmItems, estimatedTokens);
    }

    private LlmInputItem hydrateItem(UUID userId, LlmInputItem item) {
        if (!"message".equals(item.type()) || item.content().isEmpty()) {
            // Reasoning (including encrypted_content), function_call, function_call_output replay verbatim.
            return item;
        }
        boolean modified = false;
        List<LlmContentPart> hydratedParts = new ArrayList<>(item.content().size());
        for (LlmContentPart part : item.content()) {
            if ("input_image".equals(part.type())) {
                if (part.assetId() != null) {
                    modified = true;
                    Optional<String> dataUri = mediaHydrator.hydrateImageAsDataUri(userId, part.assetId());
                    if (dataUri.isPresent()) {
                        hydratedParts.add(LlmContentPart.inputImageDataUri(dataUri.get(), part.detail()));
                    } else {
                        hydratedParts.add(LlmContentPart.inputText("[image unavailable: " + part.assetId() + "]"));
                    }
                } else if (part.imageUrl() != null) {
                    if (!part.imageUrl().startsWith("data:image/")) {
                        throw new IllegalStateException(
                                "External or S3 image URLs are prohibited in outbound LLM context");
                    }
                    hydratedParts.add(part);
                }
            } else {
                hydratedParts.add(part);
            }
        }
        if (!modified) {
            return item;
        }
        return new LlmInputItem(
                item.type(),
                item.id(),
                item.role(),
                hydratedParts,
                item.callId(),
                item.name(),
                item.arguments(),
                item.output(),
                item.encryptedContent(),
                item.reasoningSummary());
    }

    private static String renderCheckpoint(ContextCheckpoint cp) {
        StringBuilder sb = new StringBuilder();
        sb.append("<context_checkpoint epoch=\"").append(cp.epoch()).append("\">\n");
        if (!cp.coreBaselineSnapshot().isBlank()) {
            sb.append("<core_memory_baseline rev=\"").append(cp.baselineCoreRev()).append("\">\n");
            sb.append(cp.coreBaselineSnapshot().trim()).append('\n');
            sb.append("</core_memory_baseline>\n");
        }
        if (!cp.summaryText().isBlank()) {
            sb.append("<conversation_summary>\n");
            sb.append(cp.summaryText().trim()).append('\n');
            sb.append("</conversation_summary>\n");
        }
        sb.append("</context_checkpoint>");
        return sb.toString();
    }
}
