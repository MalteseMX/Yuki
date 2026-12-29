package app.maltese.yuki.agent.context;

import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.NewContextCheckpoint;
import app.maltese.yuki.domain.agent.NewContextItem;
import app.maltese.yuki.domain.llm.LlmContentPart;
import app.maltese.yuki.domain.llm.LlmInputItem;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContextAssemblerTest {

    @Test
    void replaysEncryptedReasoningVerbatimHydratesImagesAndExcludesReasoningFromSearchText() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        ContextItemCodec codec = new ContextItemCodec(null);

        LlmInputItem imageMessage = new LlmInputItem(
                "message", null, "user",
                List.of(
                        LlmContentPart.inputText("Analyze this chart"),
                        new LlmContentPart("input_image", null, null, "high", assetId, "chart.png", "image/png")),
                null, null, null, null, null, List.of());
        LlmInputItem reasoning = LlmInputItem.reasoning("rs_1", "gAAAAAB_OPAQUE_CIPHERTEXT", List.of("checking chart"));

        ContextCheckpoint checkpoint = new ContextCheckpoint(
                1L, userId, assistantId, 2, "Previous summary", "User likes deep work", 4L, 10L, 3L, 50, Instant.now());
        List<ContextItem> stored = List.of(
                new ContextItem(11L, userId, assistantId, null, 2, 1, ContextItemType.USER_MESSAGE,
                        null, null, codec.encode(imageMessage), "Analyze this chart", 40, Instant.now()),
                new ContextItem(12L, userId, assistantId, null, 2, 1, ContextItemType.REASONING,
                        null, null, codec.encode(reasoning), "checking chart", 60, Instant.now()));

        ContextAssembler assembler = new ContextAssembler(
                stubRepository(checkpoint, stored),
                codec,
                (uid, id) -> id.equals(assetId)
                        ? Optional.of("data:image/png;base64,iVBORw0KGgo=")
                        : Optional.empty());

        AssembledContext assembled = assembler.assemble(userId, assistantId, 2);
        assertThat(assembled.llmInputItems()).hasSize(3);
        assertThat(assembled.llmInputItems().get(0).content().get(0).text())
                .contains("<context_checkpoint epoch=\"2\">")
                .contains("Previous summary")
                .contains("User likes deep work");
        assertThat(assembled.llmInputItems().get(1).content().get(1).imageUrl())
                .isEqualTo("data:image/png;base64,iVBORw0KGgo=");
        assertThat(assembled.llmInputItems().get(2).type()).isEqualTo("reasoning");
        assertThat(assembled.llmInputItems().get(2).encryptedContent()).isEqualTo("gAAAAAB_OPAQUE_CIPHERTEXT");
        assertThat(assembled.estimatedTokens()).isEqualTo(150);

        assertThat(ContextItemCodec.extractSearchText(reasoning)).isEmpty();
        assertThat(ContextItemCodec.extractSearchText(LlmInputItem.functionCallOutput("c1", "host=shanghai")))
                .isEqualTo("host=shanghai");
    }

    @Test
    void rejectsExternalImageUrls() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        String externalImagePayload = """
                {"type":"message","role":"user","content":[{"type":"input_image","image_url":"https://s3.internal/secret.png"}]}
                """;
        ContextItem invalidItem = new ContextItem(
                1L, userId, assistantId, null, 1, 1, ContextItemType.USER_MESSAGE,
                null, null, externalImagePayload, "", 10, Instant.now());

        ContextAssembler assembler = new ContextAssembler(
                stubRepository(null, List.of(invalidItem)), new ContextItemCodec(null), null);
        assertThatThrownBy(() -> assembler.assemble(userId, assistantId, 1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prohibited");
    }

    @Test
    void hydratesRecentToolMultimodalOutputsAndDegradesOlderOnes() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        UUID shot1 = UUID.randomUUID();
        UUID pdf2 = UUID.randomUUID();
        UUID shot3 = UUID.randomUUID();
        ContextItemCodec codec = new ContextItemCodec(null);

        LlmInputItem out1 = LlmInputItem.functionCallOutput("c1", "{\"step\":1}",
                List.of(LlmContentPart.inputMediaAsset(shot1, "image/jpeg", "s1.jpg", "auto")));
        LlmInputItem out2 = LlmInputItem.functionCallOutput("c2", "{\"step\":2}",
                List.of(LlmContentPart.inputMediaAsset(pdf2, "application/pdf", "doc.pdf", "auto")));
        LlmInputItem out3 = LlmInputItem.functionCallOutput("c3", "{\"step\":3}",
                List.of(LlmContentPart.inputMediaAsset(shot3, "image/jpeg", "s3.jpg", "auto")));

        List<ContextItem> stored = List.of(
                new ContextItem(1L, userId, assistantId, null, 1, 1, ContextItemType.FUNCTION_CALL_OUTPUT,
                        null, null, codec.encode(out1), "", 20, Instant.now()),
                new ContextItem(2L, userId, assistantId, null, 1, 2, ContextItemType.FUNCTION_CALL_OUTPUT,
                        null, null, codec.encode(out2), "", 20, Instant.now()),
                new ContextItem(3L, userId, assistantId, null, 1, 3, ContextItemType.FUNCTION_CALL_OUTPUT,
                        null, null, codec.encode(out3), "", 20, Instant.now()));

        app.maltese.yuki.domain.agent.MediaHydrator hydrator = new app.maltese.yuki.domain.agent.MediaHydrator() {
            @Override
            public Optional<String> hydrateImageAsDataUri(UUID uid, UUID assetId) {
                return Optional.empty();
            }

            @Override
            public Optional<app.maltese.yuki.domain.agent.HydratedMedia> hydrate(UUID uid, UUID assetId) {
                if (assetId.equals(pdf2)) {
                    return Optional.of(new app.maltese.yuki.domain.agent.HydratedMedia(
                            "application/pdf", "doc.pdf", "data:application/pdf;base64,JVBERi0="));
                }
                return Optional.of(new app.maltese.yuki.domain.agent.HydratedMedia(
                        "image/jpeg", "shot.jpg", "data:image/jpeg;base64,/9j/4AA="));
            }
        };

        ContextAssembler assembler = new ContextAssembler(stubRepository(null, stored), codec, hydrator, 2);
        AssembledContext assembled = assembler.assemble(userId, assistantId, 1);

        assertThat(assembled.llmInputItems()).hasSize(3);
        // Oldest tool media degraded to text placeholder
        assertThat(assembled.llmInputItems().get(0).content().getFirst().type()).isEqualTo("input_text");
        assertThat(assembled.llmInputItems().get(0).content().getFirst().text()).contains("s1.jpg");
        // Most recent 2 hydrated as input_file and input_image
        assertThat(assembled.llmInputItems().get(1).content().getFirst().type()).isEqualTo("input_file");
        assertThat(assembled.llmInputItems().get(1).content().getFirst().imageUrl()).startsWith("data:application/pdf;base64,");
        assertThat(assembled.llmInputItems().get(2).content().getFirst().type()).isEqualTo("input_image");
        assertThat(assembled.llmInputItems().get(2).content().getFirst().imageUrl()).startsWith("data:image/jpeg;base64,");
    }

    private static ContextRepository stubRepository(ContextCheckpoint checkpoint, List<ContextItem> items) {
        return new ContextRepository() {
            @Override
            public Optional<ContextCheckpoint> findCheckpoint(UUID assistantId, int epoch) {
                return Optional.ofNullable(checkpoint);
            }

            @Override
            public ContextCheckpoint saveCheckpoint(NewContextCheckpoint newCheckpoint) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<ContextItem> appendItems(List<NewContextItem> newItems) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<ContextItem> listEpochItems(UUID assistantId, int epoch) {
                return items;
            }

            @Override
            public int sumEpochTokens(UUID assistantId, int epoch) {
                return items.stream().mapToInt(ContextItem::tokenCount).sum();
            }
        };
    }
}
