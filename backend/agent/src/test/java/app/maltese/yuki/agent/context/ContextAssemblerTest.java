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
