package app.maltese.yuki.common.redis;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedisKeysTest {

    @Test
    void buildsNamespacedKeysAndRejectsColonInjection() {
        RedisKeys keys = RedisKeys.of("dev");
        UUID id = UUID.randomUUID();

        assertThat(keys.wsTicket("tkt123")).isEqualTo("yuki:dev:ws:ticket:tkt123");
        assertThat(keys.wsUserChannel(id)).isEqualTo("yuki:dev:ws:user:" + id);
        assertThat(keys.runCancelFlag(id)).isEqualTo("yuki:dev:cancel:run:" + id);
        assertThat(keys.dispatchDedup(id)).isEqualTo("yuki:dev:dedup:dispatch:" + id);
        assertThat(keys.browserTicket("tok123")).isEqualTo("yuki:dev:browser:ticket:tok123");
        assertThat(keys.browserAssistantTickets(id)).isEqualTo("yuki:dev:browser:assistant_tickets:" + id);
        assertThat(keys.browserEvictChannel()).isEqualTo("yuki:dev:browser:evict");

        assertThatThrownBy(() -> keys.wsTicket("bad:ticket")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> keys.browserTicket("bad:token")).isInstanceOf(IllegalArgumentException.class);
    }
}
