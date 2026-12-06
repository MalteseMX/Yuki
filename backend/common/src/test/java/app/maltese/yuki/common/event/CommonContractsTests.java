package app.maltese.yuki.common.event;

import app.maltese.yuki.common.logging.LogContext;
import app.maltese.yuki.common.logging.LogFields;
import app.maltese.yuki.common.pagination.PageRequest;
import app.maltese.yuki.common.pagination.PageResult;
import app.maltese.yuki.common.redis.RedisKeys;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommonContractsTests {

    @Test
    void logContextRestoresPreviousMdcValues() {
        MDC.clear();
        MDC.put(LogFields.REQUEST_ID, "outer-req");
        try (LogContext ignored = LogContext.open(Map.of(
                LogFields.REQUEST_ID, "inner-req",
                LogFields.USER_ID, "u-1"))) {
            assertThat(MDC.get(LogFields.REQUEST_ID)).isEqualTo("inner-req");
            assertThat(MDC.get(LogFields.USER_ID)).isEqualTo("u-1");
        }
        assertThat(MDC.get(LogFields.REQUEST_ID)).isEqualTo("outer-req");
        assertThat(MDC.get(LogFields.USER_ID)).isNull();
        MDC.clear();
    }

    @Test
    void redisKeysBuildNamespacedKeysAndRejectColons() {
        RedisKeys keys = RedisKeys.of("dev");
        UUID id = UUID.randomUUID();
        assertThat(keys.runStream(id)).isEqualTo("yuki:dev:stream:run:" + id);
        assertThat(keys.userStream(id)).isEqualTo("yuki:dev:stream:user:" + id);
        assertThat(keys.runCancelFlag(id)).isEqualTo("yuki:dev:cancel:run:" + id);
        assertThat(keys.dispatchDedup(id)).isEqualTo("yuki:dev:dedup:dispatch:" + id);
        assertThat(keys.desktopTicket("tok123")).isEqualTo("yuki:dev:desktop:ticket:tok123");
        assertThatThrownBy(() -> keys.desktopTicket("bad:token"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void paginationAndEventEnvelopeEnforceInvariants() {
        PageRequest req = PageRequest.of(null, null);
        assertThat(req.limit()).isEqualTo(PageRequest.DEFAULT_LIMIT);
        assertThat(req.offset()).isZero();

        PageResult<String> page = new PageResult<>(List.of("a", "b"), 5, 2, 0);
        assertThat(page.hasMore()).isTrue();

        EventEnvelope<String> env = new EventEnvelope<>(
                UUID.randomUUID(),
                EventType.MEMORY_INDEX_UPSERT,
                SchemaVersion.V1,
                Instant.now(),
                EventProducer.DEBEZIUM,
                UUID.randomUUID(),
                "00-trace",
                "{}");
        assertThat(env.eventType().wireValue()).isEqualTo("memory.index.upsert");
        assertThat(EventType.fromWireValue("memory.index.upsert"))
                .isEqualTo(EventType.MEMORY_INDEX_UPSERT);
        assertThat(EventType.fromWireValue("conversation.run.cancel"))
                .isEqualTo(EventType.CONVERSATION_RUN_CANCEL);
        assertThat(EventType.fromWireValue("conversation.compact.requested"))
                .isEqualTo(EventType.CONVERSATION_COMPACT_REQUESTED);
    }
}
