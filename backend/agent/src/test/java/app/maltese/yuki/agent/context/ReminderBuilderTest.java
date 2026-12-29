package app.maltese.yuki.agent.context;

import app.maltese.yuki.domain.agent.CoreMemoryDelta;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ReminderBuilderTest {

    @Test
    void injectsLocalTimeCoreMemoryDeltaScheduleSteeringAndSoftStepWarning() {
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        ReminderBuilder builder = new ReminderBuilder((uid, aid, sinceRev) -> {
            assertThat(aid).isEqualTo(assistantId);
            assertThat(sinceRev).isEqualTo(5L);
            return Optional.of(new CoreMemoryDelta(5L, 8L, false, "- preference: concise tables"));
        });

        ReminderOutput output = builder.build(new ReminderInput(
                userId,
                assistantId,
                "Asia/Shanghai",
                Instant.parse("2026-12-14T01:30:00Z"),
                500,
                500,
                5L,
                List.of("Focus on the Tuesday schedule first"),
                "Morning briefing schedule triggered"));

        assertThat(output.injectedCoreRev()).isEqualTo(8L);
        assertThat(output.softStepWarningTriggered()).isTrue();
        assertThat(output.renderedText())
                .contains("2026-12-14 09:30:00")
                .contains("<core_memory_delta from_rev=\"5\" to_rev=\"8\">")
                .contains("concise tables")
                .contains("<schedule_trigger>")
                .contains("Morning briefing")
                .contains("<mid_loop_steering>")
                .contains("Focus on the Tuesday schedule first")
                .contains("<step_budget_warning step=\"500\" hard_limit=\"550\">");
    }

    @Test
    void injectsBrowserControlUserOwnershipWhenTakeoverLockActive() {
        ReminderBuilder builder = new ReminderBuilder(null);
        ReminderOutput output = builder.build(new ReminderInput(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "UTC",
                Instant.parse("2026-12-29T12:00:00Z"),
                3,
                500,
                0L,
                List.of(),
                "",
                true));

        assertThat(output.renderedText())
                .contains("<browser_control owner=\"user\">")
                .contains("Do NOT call any browser_* tools");
    }
}
