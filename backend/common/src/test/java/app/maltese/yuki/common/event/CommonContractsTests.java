package app.maltese.yuki.common.event;

import app.maltese.yuki.common.kafka.KafkaConsumerGroups;
import app.maltese.yuki.common.kafka.KafkaPartitionKeys;
import app.maltese.yuki.common.kafka.KafkaTopics;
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
                LogFields.USER_ID, "u-1",
                LogFields.ASSISTANT_ID, "a-1"))) {
            assertThat(MDC.get(LogFields.REQUEST_ID)).isEqualTo("inner-req");
            assertThat(MDC.get(LogFields.USER_ID)).isEqualTo("u-1");
            assertThat(MDC.get(LogFields.ASSISTANT_ID)).isEqualTo("a-1");
        }
        assertThat(MDC.get(LogFields.REQUEST_ID)).isEqualTo("outer-req");
        assertThat(MDC.get(LogFields.USER_ID)).isNull();
        assertThat(MDC.get(LogFields.ASSISTANT_ID)).isNull();
        MDC.clear();
    }

    @Test
    void redisKeysBuildNamespacedKeysAndRejectColons() {
        RedisKeys keys = RedisKeys.of("dev");
        UUID id = UUID.randomUUID();
        assertThat(keys.wsTicket("tkt123")).isEqualTo("yuki:dev:ws:ticket:tkt123");
        assertThat(keys.wsUserChannel(id)).isEqualTo("yuki:dev:ws:user:" + id);
        assertThat(keys.runCancelFlag(id)).isEqualTo("yuki:dev:cancel:run:" + id);
        assertThat(keys.dispatchDedup(id)).isEqualTo("yuki:dev:dedup:dispatch:" + id);
        assertThat(keys.browserTicket("tok123")).isEqualTo("yuki:dev:browser:ticket:tok123");
        assertThat(keys.browserAssistantTickets(id)).isEqualTo("yuki:dev:browser:assistant_tickets:" + id);
        assertThat(keys.browserEvictChannel()).isEqualTo("yuki:dev:browser:evict");
        assertThatThrownBy(() -> keys.wsTicket("bad:ticket"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> keys.browserTicket("bad:token"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void kafkaTopicsAndPartitionKeysAlignWithMultiAssistantContracts() {
        UUID assistantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        assertThat(KafkaTopics.ASSISTANT_DISPATCH).isEqualTo("yuki." + KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH);
        assertThat(KafkaTopics.PUSH_OUTBOUND).isEqualTo("yuki." + KafkaTopics.AGGREGATE_PUSH_OUTBOUND);
        assertThat(KafkaConsumerGroups.ASSISTANT_DISPATCHER).isEqualTo("yuki-assistant-dispatcher");
        assertThat(KafkaConsumerGroups.PUSH_SENDER).isEqualTo("yuki-push-sender");
        assertThat(KafkaPartitionKeys.forAssistant(assistantId)).isEqualTo(assistantId.toString());
        assertThat(KafkaPartitionKeys.forUser(userId)).isEqualTo(userId.toString());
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
                EventType.ASSISTANT_MESSAGE_CREATED,
                SchemaVersion.V1,
                Instant.now(),
                EventProducer.DEBEZIUM,
                UUID.randomUUID(),
                "00-trace",
                "{}");
        assertThat(env.eventType().wireValue()).isEqualTo("assistant.message.created");
        for (EventType type : EventType.values()) {
            assertThat(EventType.fromWireValue(type.wireValue())).isEqualTo(type);
        }
    }
}
