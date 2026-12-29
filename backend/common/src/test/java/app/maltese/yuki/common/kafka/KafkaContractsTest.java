package app.maltese.yuki.common.kafka;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaContractsTest {

    @Test
    void alignsTopicsConsumerGroupsAndPartitionKeys() {
        UUID assistantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        assertThat(KafkaTopics.ASSISTANT_DISPATCH).isEqualTo("yuki." + KafkaTopics.AGGREGATE_ASSISTANT_DISPATCH);
        assertThat(KafkaTopics.PUSH_OUTBOUND).isEqualTo("yuki." + KafkaTopics.AGGREGATE_PUSH_OUTBOUND);
        assertThat(KafkaConsumerGroups.ASSISTANT_DISPATCHER).isEqualTo("yuki-assistant-dispatcher");
        assertThat(KafkaConsumerGroups.PUSH_SENDER).isEqualTo("yuki-push-sender");
        assertThat(KafkaPartitionKeys.forAssistant(assistantId)).isEqualTo(assistantId.toString());
        assertThat(KafkaPartitionKeys.forUser(userId)).isEqualTo(userId.toString());
    }
}
