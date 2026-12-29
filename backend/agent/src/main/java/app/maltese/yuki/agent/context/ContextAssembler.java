package app.maltese.yuki.agent.context;

import app.maltese.yuki.common.text.TokenEstimator;
import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.HydratedMedia;
import app.maltese.yuki.domain.agent.MediaHydrator;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Assembles the active L0 context window from PostgreSQL, replays
 * {@code reasoning.encrypted_content} verbatim, and hydrates multimodal
 * ({@code input_image}, {@code input_file}, {@code input_audio}) references in both
 * {@code message} and {@code function_call_output} items into Base64 {@code data:...} URIs.
 */
public final class ContextAssembler {

    public static final int DEFAULT_MAX_HYDRATED_TOOL_MEDIA_ITEMS = 2;

    private final ContextRepository contextRepository;
    private final ContextItemCodec codec;
    private final MediaHydrator mediaHydrator;
    private final int maxHydratedToolMediaItems;

    public ContextAssembler(
            ContextRepository contextRepository,
            ContextItemCodec codec,
            MediaHydrator mediaHydrator) {
        this(contextRepository, codec, mediaHydrator, DEFAULT_MAX_HYDRATED_TOOL_MEDIA_ITEMS);
    }

    public ContextAssembler(
            ContextRepository contextRepository,
            ContextItemCodec codec,
            MediaHydrator mediaHydrator,
            int maxHydratedToolMediaItems) {
        this.contextRepository = DomainPreconditions.requireNonNull(contextRepository, "contextRepository");
        this.codec = codec == null ? new ContextItemCodec(null) : codec;
        this.mediaHydrator = mediaHydrator == null ? MediaHydrator.empty() : mediaHydrator;
        this.maxHydratedToolMediaItems = Math.max(1, maxHydratedToolMediaItems);
    }

    public AssembledContext assemble(UUID userId, UUID assistantId, int epoch) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonNull(assistantId, "assistantId");
        DomainPreconditions.requirePositive(epoch, "epoch");

        ContextCheckpoint checkpoint = contextRepository.findCheckpoint(assistantId, epoch).orElse(null);
        List<ContextItem> items = contextRepository.listEpochItems(assistantId, epoch);

        List<LlmInputItem> decodedItems = new ArrayList<>(items.size());
        for (ContextItem item : items) {
            decodedItems.add(codec.decode(item.payloadJson()));
        }

        // Only hydrate the most recent N tool multimodal outputs to keep token usage bounded.
        Set<Integer> allowedToolMediaIndices = new HashSet<>();
        for (int i = decodedItems.size() - 1; i >= 0 && allowedToolMediaIndices.size() < maxHydratedToolMediaItems; i--) {
            LlmInputItem decoded = decodedItems.get(i);
            if ("function_call_output".equals(decoded.type()) && hasMultimodalParts(decoded)) {
                allowedToolMediaIndices.add(i);
            }
        }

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

        for (int i = 0; i < decodedItems.size(); i++) {
            LlmInputItem decoded = decodedItems.get(i);
            boolean allowHydrate = !"function_call_output".equals(decoded.type())
                    || allowedToolMediaIndices.contains(i);
            LlmInputItem hydrated = hydrateItem(userId, decoded, allowHydrate);
            llmItems.add(hydrated);
            ContextItem item = items.get(i);
            estimatedTokens += item.tokenCount() > 0
                    ? item.tokenCount()
                    : TokenEstimator.estimateText(item.payloadJson());
        }

        return new AssembledContext(epoch, checkpoint, items, llmItems, estimatedTokens);
    }

    private LlmInputItem hydrateItem(UUID userId, LlmInputItem item, boolean allowHydrate) {
        if ((!"message".equals(item.type()) && !"function_call_output".equals(item.type()))
                || item.content().isEmpty()) {
            return item;
        }
        boolean modified = false;
        List<LlmContentPart> hydratedParts = new ArrayList<>(item.content().size());
        for (LlmContentPart part : item.content()) {
            if (part.isMultimodalInput()) {
                if (!allowHydrate) {
                    modified = true;
                    String label = (part.filename() != null && !part.filename().isBlank())
                            ? part.filename()
                            : (part.assetId() != null ? part.assetId().toString() : part.type());
                    hydratedParts.add(LlmContentPart.inputText("[media omitted from older step: " + label + "]"));
                    continue;
                }
                if (part.assetId() != null) {
                    modified = true;
                    Optional<HydratedMedia> mediaOpt = mediaHydrator.hydrate(userId, part.assetId());
                    if (mediaOpt.isPresent()) {
                        HydratedMedia media = mediaOpt.get();
                        String filename = (part.filename() != null && !part.filename().isBlank())
                                ? part.filename()
                                : media.filename();
                        hydratedParts.add(LlmContentPart.inputMediaDataUri(
                                media.mimeType(), filename, media.dataUri(), part.detail()));
                    } else {
                        String kind = "input_image".equals(part.type()) ? "image" : "media";
                        hydratedParts.add(LlmContentPart.inputText("[" + kind + " unavailable: " + part.assetId() + "]"));
                    }
                } else if (part.imageUrl() != null) {
                    if (!isAllowedDataUri(part.type(), part.imageUrl())) {
                        throw new IllegalStateException(
                                "External or S3 media URLs are prohibited in outbound LLM context");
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

    private static boolean hasMultimodalParts(LlmInputItem item) {
        for (LlmContentPart part : item.content()) {
            if (part.isMultimodalInput()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAllowedDataUri(String partType, String uri) {
        if (uri == null) {
            return false;
        }
        return switch (partType) {
            case "input_image" -> uri.startsWith("data:image/");
            case "input_audio" -> uri.startsWith("data:audio/");
            case "input_file" -> uri.startsWith("data:");
            default -> false;
        };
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
