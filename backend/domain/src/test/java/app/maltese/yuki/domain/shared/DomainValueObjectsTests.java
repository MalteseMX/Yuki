package app.maltese.yuki.domain.shared;

import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditAccountStatus;
import app.maltese.yuki.domain.workspace.WorkspaceNode;
import app.maltese.yuki.domain.workspace.WorkspaceNodeType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DomainValueObjectsTests {

    @Test
    void moneyArithmeticAndOverflowProtectionWork() {
        Money balance = Money.ofUsd(10);
        Money reserved = Money.ofMicros(250_000);
        assertThat(balance.micros()).isEqualTo(10_000_000L);
        assertThat(balance.minus(reserved).micros()).isEqualTo(9_750_000L);

        CreditAccount account = new CreditAccount(
                UUID.randomUUID(),
                balance,
                reserved,
                CreditAccountStatus.ACTIVE,
                "",
                null,
                Instant.now());
        assertThat(account.available()).isEqualTo(Money.ofMicros(9_750_000L));
        assertThat(account.isFrozen()).isFalse();
    }

    @Test
    void platformLimitsComputeCompactThreshold() {
        assertThat(PlatformLimits.compactThresholdTokens(1_000_000, 0.80)).isEqualTo(800_000);
        assertThat(PlatformLimits.shouldCompact(799_999, 1_000_000, 0.80)).isFalse();
        assertThat(PlatformLimits.shouldCompact(800_000, 1_000_000, 0.80)).isTrue();
        assertThat(PlatformLimits.MAX_SUBAGENT_DEPTH).isEqualTo(1);
        assertThat(PlatformLimits.DEFAULT_COALESCE_MS).isEqualTo(1_500);
    }

    @Test
    void wireEnumsParseStrictly() {
        assertThat(ReasoningEffort.fromWire("xhigh")).isEqualTo(ReasoningEffort.XHIGH);
        assertThatThrownBy(() -> ReasoningEffort.fromWire("invalid"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void workspaceNodeNormalizesPathAndRejectsTraversal() {
        Instant now = Instant.now();
        WorkspaceNode node = new WorkspaceNode(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "/research-notes/plan.md",
                "/research-notes/",
                "plan.md",
                WorkspaceNodeType.FILE,
                "text/markdown",
                128,
                "etag-1",
                1,
                "assistants/1/plan.md",
                "# Plan",
                now,
                now);
        assertThat(node.path()).isEqualTo("research-notes/plan.md");
        assertThat(node.parentPath()).isEqualTo("research-notes");

        assertThatThrownBy(() -> new WorkspaceNode(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "../escape.txt",
                "",
                "escape.txt",
                WorkspaceNodeType.FILE,
                "text/plain",
                1,
                "",
                1,
                "",
                "",
                now,
                now)).isInstanceOf(IllegalArgumentException.class);
    }
}
