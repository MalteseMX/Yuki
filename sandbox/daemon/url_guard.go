package main

import (
	"errors"
	"fmt"
	"net"
	"net/netip"
	"net/url"
	"strings"
)

// ValidateNavURL enforces safe browser navigation targets: only http/https (or about:blank),
// no embedded credentials, and blocks loopback/private/link-local/cloud-metadata addresses
// unless allowPrivate is explicitly enabled for local development.
func ValidateNavURL(raw string, allowPrivate bool) error {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return errors.New("url must not be blank")
	}
	if strings.EqualFold(trimmed, "about:blank") {
		return nil
	}
	parsed, err := url.Parse(trimmed)
	if err != nil {
		return fmt.Errorf("invalid url: %w", err)
	}
	scheme := strings.ToLower(parsed.Scheme)
	if scheme != "http" && scheme != "https" {
		return fmt.Errorf("blocked url scheme %q: only http and https are allowed", parsed.Scheme)
	}
	if parsed.User != nil {
		return errors.New("blocked url with embedded credentials")
	}
	host := strings.ToLower(strings.TrimSpace(parsed.Hostname()))
	if host == "" {
		return errors.New("url must include a host")
	}
	if allowPrivate {
		return nil
	}
	if host == "localhost" || strings.HasSuffix(host, ".localhost") ||
		host == "metadata.google.internal" || strings.HasSuffix(host, ".internal") {
		return fmt.Errorf("blocked navigation to private host %q", host)
	}
	if addr, err := netip.ParseAddr(host); err == nil {
		if isBlockedAddr(addr) {
			return fmt.Errorf("blocked navigation to non-public IP %q", host)
		}
		return nil
	}
	// Resolve DNS when possible; if DNS fails, allow Chromium itself to surface the network error,
	// unless any resolved IP falls into a blocked private/metadata range.
	if ips, err := net.LookupIP(host); err == nil {
		for _, ip := range ips {
			if addr, ok := netip.AddrFromSlice(ip); ok && isBlockedAddr(addr) {
				return fmt.Errorf("blocked navigation to host %q resolving to non-public IP", host)
			}
		}
	}
	return nil
}

func isBlockedAddr(addr netip.Addr) bool {
	addr = addr.Unmap()
	if addr.IsLoopback() || addr.IsPrivate() || addr.IsLinkLocalUnicast() ||
		addr.IsLinkLocalMulticast() || addr.IsMulticast() || addr.IsUnspecified() {
		return true
	}
	// Block CGNAT 100.64.0.0/10 and cloud metadata 169.254.169.254 (already link-local)
	cgnat := netip.MustParsePrefix("100.64.0.0/10")
	if cgnat.Contains(addr) {
		return true
	}
	return false
}
