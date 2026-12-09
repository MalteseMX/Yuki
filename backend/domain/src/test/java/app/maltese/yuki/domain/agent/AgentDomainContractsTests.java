package app.maltese.yuki.domain.agent;

import app.maltese.yuki.domain.account.AuthVerificationPurpose;
import app.maltese.yuki.domain.account.DevicePlatform;
import app.maltese.yuki.domain.assistant.Assistant;
import app.maltese.yuki.domain.assistant.AssistantStatus;
import app.maltese.yuki.domain.assistant.MessageRole;
import app.maltese.yuki.domain.assistant.MessageSenderType;
import app.maltese.yuki.domain.assistant.NewAssistant;
import app.maltese.yuki.domain.assistant.ScheduleType;
import app.maltese.yuki.domain.billing.CreditAccountStatus;
import app.maltese.yuki.domain.billing.CreditLedgerKind;
import app.maltese.yuki.domain.billing.CreditSourceType;
import app.maltese.yuki.domain.desktop.DesktopStatus;
import app.maltese.yuki.domain.memory.CoreMemoryAuthor;
import app.maltese.yuki.domain.memory.EpochSummaryStatus;
import app.maltese.yuki.domain.shared.JsonObject;
import app.maltese.yuki.domain.tool.ReviewDecisionType;
import app.maltese.yuki.domain.tool.RiskLevel;
import app.maltese.yuki.domain.tool.ToolApprovalStatus;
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
        for (WsEventType type : WsEventType.values()) {
            assertThat(WsEventType.fromWire(type.wireValue())).isEqualTo(type);
        }
        for (AssistantStatus status : AssistantStatus.values()) {
            assertThat(AssistantStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        for (MessageRole role : MessageRole.values()) {
            assertThat(MessageRole.fromWire(role.wireValue())).isEqualTo(role);
        }
        for (MessageSenderType sender : MessageSenderType.values()) {
            assertThat(MessageSenderType.fromWire(sender.wireValue())).isEqualTo(sender);
        }
        for (ScheduleType type : ScheduleType.values()) {
            assertThat(ScheduleType.fromWire(type.wireValue())).isEqualTo(type);
        }
        for (DevicePlatform platform : DevicePlatform.values()) {
            assertThat(DevicePlatform.fromWire(platform.wireValue())).isEqualTo(platform);
        }
        for (AuthVerificationPurpose purpose : AuthVerificationPurpose.values()) {
            assertThat(AuthVerificationPurpose.fromWire(purpose.wireValue())).isEqualTo(purpose);
        }
        for (CreditAccountStatus status : CreditAccountStatus.values()) {
            assertThat(CreditAccountStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        for (CreditLedgerKind kind : CreditLedgerKind.values()) {
            assertThat(CreditLedgerKind.fromWire(kind.wireValue())).isEqualTo(kind);
        }
        for (CreditSourceType source : CreditSourceType.values()) {
            assertThat(CreditSourceType.fromWire(source.wireValue())).isEqualTo(source);
        }
        for (CoreMemoryAuthor author : CoreMemoryAuthor.values()) {
            assertThat(CoreMemoryAuthor.fromWire(author.wireValue())).isEqualTo(author);
        }
        for (EpochSummaryStatus status : EpochSummaryStatus.values()) {
            assertThat(EpochSummaryStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        for (DesktopStatus status : DesktopStatus.values()) {
            assertThat(DesktopStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        for (ReviewDecisionType decision : ReviewDecisionType.values()) {
            assertThat(ReviewDecisionType.fromWire(decision.wireValue())).isEqualTo(decision);
        }
        for (RiskLevel level : RiskLevel.values()) {
            assertThat(RiskLevel.fromWire(level.wireValue())).isEqualTo(level);
        }
        for (ToolApprovalStatus status : ToolApprovalStatus.values()) {
            assertThat(ToolApprovalStatus.fromWire(status.wireValue())).isEqualTo(status);
        }

        assertThat(AgentRunStatus.RUNNING.isTerminal()).isFalse();
        assertThat(AgentRunStatus.COMPLETED.isTerminal()).isTrue();
        assertThat(WsEventType.RUN_COMPLETED.isTerminalRunEvent()).isTrue();
        assertThat(WsEventType.RUN_FAILED.isTerminalRunEvent()).isTrue();
        assertThat(WsEventType.MESSAGE_CREATED.isTerminalRunEvent()).isFalse();
    }

    @Test
    void newAgentRunDefaultsRootIdAndEnforcesMaxDepthOne() {
        UUID runId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        NewAgentRun run = new NewAgentRun(
                runId,
                userId,
                assistantId,
                null,
                null,
                0,
                null,
                "assistant-loop:u:a",
                TriggerType.USER_MESSAGE);

        assertThat(run.rootRunId()).isEqualTo(runId);
        assertThat(run.agentRole()).isEqualTo("main");

        assertThatThrownBy(() -> new NewAgentRun(
                UUID.randomUUID(),
                userId,
                assistantId,
                runId,
                runId,
                2,
                "researcher",
                "subagent-run:u:s",
                TriggerType.SUBAGENT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void coreMemoryDeltaAndAssistantValidateInvariants() {
        CoreMemoryDelta delta = new CoreMemoryDelta(3, 5, false, "- preference: dark mode");
        assertThat(delta.hasContent()).isTrue();
        assertThatThrownBy(() -> new CoreMemoryDelta(5, 3, false, "bad"))
                .isInstanceOf(IllegalArgumentException.class);

        UUID userId = UUID.randomUUID();
        NewAssistant newAssistant = new NewAssistant(
                userId, "Yuki", null, null, null, null, null, null);
        assertThat(newAssistant.modelName()).isEqualTo("gpt-5.2");
        assertThat(newAssistant.bio()).isEmpty();

        Instant now = Instant.now();
        Assistant assistant = new Assistant(
                UUID.randomUUID(),
                userId,
                "Yuki",
                null,
                "Personal agent",
                "You are Yuki.",
                "gpt-5.2",
                JsonObject.EMPTY_OBJECT,
                JsonObject.EMPTY_OBJECT,
                10,
                8,
                2,
                1,
                0,
                true,
                false,
                now,
                now,
                now);
        assertThat(assistant.unreadCount()).isEqualTo(2);
    }
}
