package app.maltese.yuki.common.net;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.util.Locale;

/**
 * Validates outbound HTTP(S) target URIs and blocks private, loopback, link-local,
 * carrier-grade NAT, and reserved IP ranges when private endpoints are disallowed.
 */
public final class OutboundUrlGuard {

    private OutboundUrlGuard() {
    }

    public static URI validateHttpUri(String rawUrl, boolean allowPrivateAddresses) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalArgumentException("URL must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid URL: " + rawUrl, ex);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException("URL must use http or https");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("URL host is missing");
        }
        if (uri.getUserInfo() != null && !uri.getUserInfo().isBlank()) {
            throw new IllegalArgumentException("URL must not contain embedded credentials");
        }
        if (allowPrivateAddresses) {
            return uri;
        }
        try {
            for (InetAddress addr : InetAddress.getAllByName(host)) {
                if (isForbiddenPrivateAddress(addr)) {
                    throw new IllegalArgumentException("URL resolves to forbidden private or reserved address");
                }
            }
        } catch (IOException ex) {
            throw new IllegalArgumentException("Cannot resolve host: " + host, ex);
        }
        return uri;
    }

    public static boolean isForbiddenPrivateAddress(InetAddress addr) {
        if (addr == null) {
            return true;
        }
        if (addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = addr.getAddress();
        if (addr instanceof Inet4Address && bytes.length == 4) {
            return isForbiddenIpv4Bytes(bytes, 0);
        }
        if (addr instanceof Inet6Address && bytes.length == 16) {
            // Unique local addresses (fc00::/7)
            int first = bytes[0] & 0xFF;
            if ((first & 0xFE) == 0xFC) {
                return true;
            }
            // IPv4-mapped IPv6 (::ffff:0:0/96)
            if (isIpv4Mapped(bytes)) {
                return isForbiddenIpv4Bytes(bytes, 12);
            }
        }
        return false;
    }

    private static boolean isForbiddenIpv4Bytes(byte[] b, int offset) {
        int b0 = b[offset] & 0xFF;
        int b1 = b[offset + 1] & 0xFF;
        // 0.0.0.0/8 ("this network")
        if (b0 == 0) {
            return true;
        }
        // 10.0.0.0/8, 127.0.0.0/8
        if (b0 == 10 || b0 == 127) {
            return true;
        }
        // 100.64.0.0/10 (CGNAT / RFC 6598)
        if (b0 == 100 && (b1 & 0xC0) == 64) {
            return true;
        }
        // 169.254.0.0/16 (link-local / cloud metadata)
        if (b0 == 169 && b1 == 254) {
            return true;
        }
        // 172.16.0.0/12
        if (b0 == 172 && (b1 & 0xF0) == 16) {
            return true;
        }
        // 192.168.0.0/16
        if (b0 == 192 && b1 == 168) {
            return true;
        }
        // 198.18.0.0/15 (benchmarking)
        if (b0 == 198 && (b1 == 18 || b1 == 19)) {
            return true;
        }
        // 224.0.0.0/4 (multicast) and 240.0.0.0/4 (reserved / broadcast)
        return b0 >= 224;
    }

    private static boolean isIpv4Mapped(byte[] b) {
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF;
    }
}
