package app.maltese.yuki.common.net;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboundUrlGuardTest {

    @Test
    void rejectsNonHttpSchemesAndEmbeddedCredentials() {
        assertThatThrownBy(() -> OutboundUrlGuard.validateHttpUri("file:///etc/passwd", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("http or https");
        assertThatThrownBy(() -> OutboundUrlGuard.validateHttpUri("ftp://example.com/file", false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutboundUrlGuard.validateHttpUri("https://user:pass@example.com/v1", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("credentials");
    }

    @Test
    void blocksPrivateLoopbackMetadataCgnatUlaAndMappedIpv6() throws Exception {
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("127.0.0.1"))).isTrue();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("10.0.0.5"))).isTrue();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("169.254.169.254"))).isTrue();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("100.64.0.1"))).isTrue();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("100.127.255.254"))).isTrue();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("192.168.1.1"))).isTrue();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("198.18.0.1"))).isTrue();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("0.0.0.0"))).isTrue();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("fd00::1"))).isTrue();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("::1"))).isTrue();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(
                InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xff, (byte) 0xff, 10, 0, 0, 1})))
                .isTrue();

        // Public addresses are permitted
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("1.1.1.1"))).isFalse();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("8.8.8.8"))).isFalse();
        assertThat(OutboundUrlGuard.isForbiddenPrivateAddress(InetAddress.getByName("100.128.0.1"))).isFalse();
    }
}
