package app.maltese.yuki.agent.context;

import app.maltese.yuki.domain.agent.ContextCheckpoint;
import app.maltese.yuki.domain.agent.ContextItem;
import app.maltese.yuki.domain.agent.ContextItemType;
import app.maltese.yuki.domain.agent.ContextRepository;
import app.maltese.yuki.domain.agent.CoreMemoryDelta;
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

class ContextAssemblerAndReminderTest {

    @Test
    void contextAssemblerReplaysEncryptedReasoningVerbatimAndHydratesImagesToBase64() {
        UUID userId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        ContextItemCodec codec = new ContextItemCodec(null);

        LlmInputItem imageMsg = new LlmInputItem(
                "message", null, "user",
                List.of(
                        LlmContentPart.inputText("Analyze this chart"),
                        new LlmContentPart("input_image", null, null, "high", assetId, "chart.png", "image/png")),
                null, null, null, null, null, List.of());
        LlmInputItem reasoning = LlmInputItem.reasoning("rs_1", "gAAAAAB_OPAQUE_CIPHERTEXT", List.of("checking chart"));

        ContextCheckpoint cp = new ContextCheckpoint(
                1L, userId, convId, 2, "Previous summary", "User likes deep work", 4L, 10L, 3L, 50, Instant.now());
        List<ContextItem> stored = List.of(
                new ContextItem(11L, userId, convId, null, 2, 1, ContextItemType.USER_MESSAGE,
                        null, null, codec.encode(imageMsg), "Analyze this chart", 40, Instant.now()),
                new ContextItem(12L, userId, convId, null, 2, 1, ContextItemType.REASONING,
                        null, null, codec.encode(reasoning), "checking chart", 60, Instant.now()));

        ContextRepository repo = stubRepo(cp, stored);
        ContextAssembler assembler = new ContextAssembler(
                repo,
                codec,
                (uid, aid) -> aid.equals(assetId)
                        ? Optional.of("data:image/png;base64,iVBORw0KGgo=")
                        : Optional.empty());

        AssembledContext assembled = assembler.assemble(userId, convId, 2);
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
        // Platform Memory V2 blacklist: reasoning must never emit search_text
        assertThat(ContextItemCodec.extractSearchText(reasoning)).isEmpty();
        assertThat(ContextItemCodec.extractSearchText(LlmInputItem.functionCallOutput("c1", "host=shanghai")))
                .isEqualTo("host=shanghai");
    }

    @Test
    void contextAssemblerRejectsExternalImageUrls() {
        UUID userId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        String badPayload = """
                {"type":"message","role":"user","content":[{"type":"input_image","image_url":"https://s3.internal/secret.png"}]}
                """;
        ContextItem badItem = new ContextItem(
                1L, userId, convId, null, 1, 1, ContextItemType.USER_MESSAGE,
                null, null, badPayload, "", 10, Instant.now());

        ContextAssembler assembler = new ContextAssembler(stubRepo(null, List.of(badItem)), new ContextItemCodec(null), null);
        assertThatThrownBy(() -> assembler.assemble(userId, convId, 1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prohibited");
    }

    @Test
    void reminderBuilderInjectsLocalTimeDeltaSteeringScheduleAndSoftStepWarning() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        ReminderBuilder builder = new ReminderBuilder((uid, aid, sinceRev) -> {
            assertThat(aid).isEqualTo(assistantId);
            assertThat(sinceRev).isEqualTo(5L);
            return Optional.of(new CoreMemoryDelta(5L, 8L, false, "- preference: concise tables"));
        });

        ReminderOutput out = builder.build(new ReminderInput(
                userId,
                assistantId,
                "Asia/Shanghai",
                Instant.parse("2026-12-14T01:30:00Z"),
                500,
                500,
                5L,
                List.of("Focus on the Tuesday schedule first"),
                "Morning briefing schedule triggered"));

        assertThat(out.injectedCoreRev()).isEqualTo(8L);
        assertThat(out.softStepWarningTriggered()).isTrue();
        assertThat(out.renderedText())
                .contains("2026-12-14 09:30:00")
                .contains("<core_memory_delta from_rev=\"5\" to_rev=\"8\">")
                .contains("concise tables")
                .contains("<schedule_trigger>")
                .contains("Morning briefing")
                .contains("<mid_loop_steering>")
                .contains("Focus on the Tuesday schedule first")
                .contains("<step_budget_warning step=\"500\" hard_limit=\"550\">");
    }

    private static ContextRepository stubRepo(ContextCheckpoint cp, List<ContextItem> items) {
        return new ContextRepository() {
            @Override
            public Optional<ContextCheckpoint> findCheckpoint(UUID conversationId, int epoch) {
                return Optional.ofNullable(cp);
            }

            @Override
            public ContextCheckpoint saveCheckpoint(NewContextCheckpoint checkpoint) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<ContextItem> appendItems(List<NewContextItem> newItems) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<ContextItem> listEpochItems(UUID conversationId, int epoch) {
                return items;
            }

            @Override
            public int sumEpochTokens(UUID conversationId, int epoch) {
                return items.stream().mapToInt(ContextItem::tokenCount).sum();
            }
        };
    }
}
