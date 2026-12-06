package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.conversation.Folder;
import app.maltese.yuki.domain.conversation.NewFolder;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentDomainContractsTests {

    @Test
    void wireEnumsRoundTripAllValues() {
        for (TriggerType type : TriggerType.values()) {
            assertThat(TriggerType.fromWire(type.wireValue())).isEqualTo(type);
        }
        for (AgentRunStatus status : AgentRunStatus.values()) {
            assertThat(AgentRunStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        for (ContextItemType type : ContextItemType.values()) {
            assertThat(ContextItemType.fromWire(type.wireValue())).isEqualTo(type);
        }
        for (RunEventType type : RunEventType.values()) {
            assertThat(RunEventType.fromWire(type.wireValue())).isEqualTo(type);
        }
        assertThat(AgentRunStatus.RUNNING.isTerminal()).isFalse();
        assertThat(AgentRunStatus.COMPLETED.isTerminal()).isTrue();
        assertThat(RunEventType.RUN_COMPLETED.isTerminalRunEvent()).isTrue();
        assertThat(RunEventType.RUN_MESSAGE_DELTA.isTerminalRunEvent()).isFalse();
    }

    @Test
    void newAgentRunDefaultsRootIdAndRole() {
        UUID runId = UUID.randomUUID();
        NewAgentRun run = new NewAgentRun(
                runId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                null,
                0,
                null,
                "conversation-loop:u:c",
                TriggerType.USER_MESSAGE);

        assertThat(run.rootRunId()).isEqualTo(runId);
        assertThat(run.agentRole()).isEqualTo("main");
    }

    @Test
    void coreMemoryDeltaAndFolderValidateInvariants() {
        CoreMemoryDelta delta = new CoreMemoryDelta(3, 5, false, "- preference: dark mode");
        assertThat(delta.hasContent()).isTrue();
        assertThatThrownBy(() -> new CoreMemoryDelta(5, 3, false, "bad"))
                .isInstanceOf(IllegalArgumentException.class);

        UUID userId = UUID.randomUUID();
        NewFolder newFolder = new NewFolder(userId, "Daily Planner", null, 1);
        assertThat(newFolder.icon()).isEmpty();
        Folder folder = new Folder(UUID.randomUUID(), userId, "Daily Planner", "folder", 1, Instant.now(), Instant.now());
        assertThat(folder.name()).isEqualTo("Daily Planner");
    }
}
