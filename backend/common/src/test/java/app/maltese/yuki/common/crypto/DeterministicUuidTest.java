package app.maltese.yuki.common.crypto;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DeterministicUuidTest {

    @Test
    void generatesStableVersionFiveUuidsForIdenticalInputs() {
        UUID namespace = UUID.nameUUIDFromBytes("yuki-run".getBytes(StandardCharsets.UTF_8));
        UUID first = DeterministicUuid.uuidV5(namespace, "step:1:call:0");
        UUID second = DeterministicUuid.uuidV5(namespace, "step:1:call:0");
        UUID distinct = DeterministicUuid.uuidV5(namespace, "step:1:call:1");

        assertThat(first).isEqualTo(second);
        assertThat(first).isNotEqualTo(distinct);
        assertThat(first.version()).isEqualTo(5);
        assertThat(first.variant()).isEqualTo(2);
    }
}
