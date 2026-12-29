package main

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/gorilla/websocket"
)

type memoryTicketLookup struct {
	mu      sync.RWMutex
	tickets map[string]ResolvedTicket
}

func (m *memoryTicketLookup) Resolve(_ context.Context, token string) (ResolvedTicket, bool) {
	m.mu.RLock()
	t, ok := m.tickets[token]
	m.mu.RUnlock()
	if !ok || t.IsExpired(time.Now()) {
		return ResolvedTicket{}, false
	}
	return t, true
}

func TestGatewayRelaysRfbControlMetricsAndEvicts(t *testing.T) {
	const expectedToken = "sandbox-secret-token"
	const expectedE2BToken = "e2b-proxy-secret-token"
	var lastAuth atomic.Value
	lastAuth.Store("")

	// Start mock sandbox daemon supporting /ws/rfb (binary echo) and /ws/control (ping->pong)
	upgrader := websocket.Upgrader{CheckOrigin: func(*http.Request) bool { return true }}
	mockDaemon := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		tok := r.Header.Get("X-Yuki-Sandbox-Token")
		lastAuth.Store(tok)
		if tok != expectedToken || r.Header.Get("e2b-traffic-access-token") != expectedE2BToken {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		conn, err := upgrader.Upgrade(w, r, nil)
		if err != nil {
			return
		}
		defer func() { _ = conn.Close() }()
		for {
			mt, data, err := conn.ReadMessage()
			if err != nil {
				return
			}
			if r.URL.Path == "/ws/rfb" && mt == websocket.BinaryMessage {
				if err := conn.WriteMessage(websocket.BinaryMessage, data); err != nil {
					return
				}
			} else if r.URL.Path == "/ws/control" && mt == websocket.TextMessage {
				if strings.Contains(string(data), "ping") {
					if err := conn.WriteMessage(websocket.TextMessage, []byte(`{"type":"pong"}`)); err != nil {
						return
					}
				}
			}
		}
	}))
	defer mockDaemon.Close()

	lookup := &memoryTicketLookup{tickets: make(map[string]ResolvedTicket)}
	registry := NewSessionRegistry(nil)
	evictSub := NewEvictSubscriber(registry, nil)
	gateway := httptest.NewServer(NewGatewayMux(lookup, registry, nil))
	defer gateway.Close()

	// 1. /healthz
	resp, err := http.Get(gateway.URL + "/healthz")
	if err != nil {
		t.Fatalf("GET /healthz failed: %v", err)
	}
	body, _ := io.ReadAll(resp.Body)
	_ = resp.Body.Close()
	if resp.StatusCode != http.StatusOK || !strings.Contains(string(body), `"status":"ok"`) {
		t.Fatalf("unexpected /healthz response: status=%d body=%s", resp.StatusCode, string(body))
	}

	wsBase := "ws" + strings.TrimPrefix(gateway.URL, "http")

	// 2. Invalid ticket rejected with close code 4401
	badConn, _, err := websocket.DefaultDialer.Dial(wsBase+"/ws/rfb?ticket=bad-ticket", nil)
	if err != nil {
		t.Fatalf("dial invalid ticket failed: %v", err)
	}
	_, _, err = badConn.ReadMessage()
	_ = badConn.Close()
	var closeErr *websocket.CloseError
	if !isCloseCode(err, InvalidTicketCloseCode, &closeErr) {
		t.Fatalf("expected close code %d for invalid ticket, got %v", InvalidTicketCloseCode, err)
	}

	// 3. Expired ticket rejected with close code 4401
	lookup.tickets["expired-ticket"] = ResolvedTicket{
		Token:           "expired-ticket",
		UserID:          "u-1",
		AssistantID:     "a-1",
		SandboxID:       "s-1",
		UpstreamBaseURL: mockDaemon.URL,
		TrafficToken:    expectedToken,
		ExpiresAt:       time.Now().Add(-10 * time.Second),
	}
	expConn, _, err := websocket.DefaultDialer.Dial(wsBase+"/ws/rfb?ticket=expired-ticket", nil)
	if err != nil {
		t.Fatalf("dial expired ticket failed: %v", err)
	}
	_, _, err = expConn.ReadMessage()
	_ = expConn.Close()
	if !isCloseCode(err, InvalidTicketCloseCode, &closeErr) {
		t.Fatalf("expected close code %d for expired ticket, got %v", InvalidTicketCloseCode, err)
	}

	// 4. Register valid ticket
	const assistantID = "11111111-1111-7111-8111-111111111111"
	const validToken = "valid-ticket-123"
	lookup.tickets[validToken] = ResolvedTicket{
		Token:           validToken,
		UserID:          "22222222-2222-7222-8222-222222222222",
		AssistantID:     assistantID,
		SandboxID:       "33333333-3333-7333-8333-333333333333",
		ExternalID:      "sbx-test",
		UpstreamBaseURL: mockDaemon.URL,
		TrafficToken:    expectedToken,
		E2BTrafficToken: expectedE2BToken,
		ExpiresAt:       time.Now().Add(5 * time.Minute),
	}

	// 5. Connect RFB binary relay (including >32 KiB payload to verify streaming pump)
	rfbConn, _, err := websocket.DefaultDialer.Dial(wsBase+"/ws/rfb?ticket="+validToken, nil)
	if err != nil {
		t.Fatalf("dial /ws/rfb failed: %v", err)
	}
	defer func() { _ = rfbConn.Close() }()

	rfbPayload := bytes.Repeat([]byte("RFB 003.008\n"), 4096) // 48 KiB
	if err := rfbConn.WriteMessage(websocket.BinaryMessage, rfbPayload); err != nil {
		t.Fatalf("rfb write failed: %v", err)
	}
	mt, echoed, err := rfbConn.ReadMessage()
	if err != nil || mt != websocket.BinaryMessage || !bytes.Equal(echoed, rfbPayload) {
		t.Fatalf("rfb echo mismatch: mt=%d len=%d err=%v", mt, len(echoed), err)
	}
	if got := lastAuth.Load().(string); got != expectedToken {
		t.Fatalf("expected upstream token %q, got %q", expectedToken, got)
	}

	// 6. Connect Control JSON relay
	ctrlConn, _, err := websocket.DefaultDialer.Dial(wsBase+"/ws/control?ticket="+validToken, nil)
	if err != nil {
		t.Fatalf("dial /ws/control failed: %v", err)
	}
	defer func() { _ = ctrlConn.Close() }()

	if err := ctrlConn.WriteMessage(websocket.TextMessage, []byte(`{"type":"ping"}`)); err != nil {
		t.Fatalf("control write failed: %v", err)
	}
	mt, ctrlResp, err := ctrlConn.ReadMessage()
	if err != nil || mt != websocket.TextMessage || !strings.Contains(string(ctrlResp), `"pong"`) {
		t.Fatalf("unexpected control reply: mt=%d body=%q err=%v", mt, string(ctrlResp), err)
	}

	if active := registry.ActiveSessionCount(); active != 2 {
		t.Fatalf("expected 2 active sessions, got %d", active)
	}

	// 7. Verify /metrics exposes Prometheus counters
	mResp, err := http.Get(gateway.URL + "/metrics")
	if err != nil {
		t.Fatalf("GET /metrics failed: %v", err)
	}
	mBody, _ := io.ReadAll(mResp.Body)
	_ = mResp.Body.Close()
	if !strings.Contains(string(mBody), "yuki_browser_gateway_active_sessions 2") {
		t.Fatalf("unexpected /metrics body:\n%s", string(mBody))
	}

	// 8. Trigger eviction and assert both sockets close immediately with 4001
	evictJSON, _ := json.Marshal(map[string]string{
		"userId":      "22222222-2222-7222-8222-222222222222",
		"assistantId": assistantID,
		"reason":      "browser_paused",
	})
	evicted := evictSub.HandlePayload(evictJSON)
	if evicted != 2 {
		t.Fatalf("expected 2 evicted sessions, got %d", evicted)
	}

	_ = rfbConn.SetReadDeadline(time.Now().Add(3 * time.Second))
	_, _, rfbErr := rfbConn.ReadMessage()
	if !isCloseCode(rfbErr, EvictCloseCode, &closeErr) {
		t.Fatalf("expected RFB close code %d after eviction, got %v", EvictCloseCode, rfbErr)
	}

	_ = ctrlConn.SetReadDeadline(time.Now().Add(3 * time.Second))
	_, _, ctrlErr := ctrlConn.ReadMessage()
	if !isCloseCode(ctrlErr, EvictCloseCode, &closeErr) {
		t.Fatalf("expected Control close code %d after eviction, got %v", EvictCloseCode, ctrlErr)
	}

	if active := registry.ActiveSessionCount(); active != 0 {
		t.Fatalf("expected 0 active sessions after eviction, got %d", active)
	}
}

func TestRedisKeysAndUpstreamURLConversion(t *testing.T) {
	keys, err := NewRedisKeys("prod")
	if err != nil {
		t.Fatalf("NewRedisKeys failed: %v", err)
	}
	tk, err := keys.BrowserTicket("tok123")
	if err != nil || tk != "yuki:prod:browser:ticket:tok123" {
		t.Fatalf("unexpected ticket key: %q err=%v", tk, err)
	}
	if _, err := keys.BrowserTicket("bad:token"); err == nil {
		t.Fatalf("expected colon token to be rejected")
	}
	if ch := keys.BrowserEvictChannel(); ch != "yuki:prod:browser:evict" {
		t.Fatalf("unexpected evict channel: %q", ch)
	}

	ticket := ResolvedTicket{UpstreamBaseURL: "https://6080-sbx1.e2b.app/"}
	if got := ticket.UpstreamWSURL("/ws/rfb"); got != "wss://6080-sbx1.e2b.app/ws/rfb" {
		t.Fatalf("unexpected wss URL: %q", got)
	}
	ticket.UpstreamBaseURL = "http://127.0.0.1:6080"
	if got := ticket.UpstreamWSURL("/ws/control"); got != "ws://127.0.0.1:6080/ws/control" {
		t.Fatalf("unexpected ws URL: %q", got)
	}
}

func TestRedactTicketKeyNeverLogsRawToken(t *testing.T) {
	raw := "yuki:prod:browser:ticket:abcdef1234567890secret"
	redacted := redactTicketKey(raw)
	if redacted != "yuki:prod:browser:ticket:abcdef…" {
		t.Fatalf("unexpected redacted key: %q", redacted)
	}
	if strings.Contains(redacted, "secret") {
		t.Fatalf("redacted key must not contain raw secret: %q", redacted)
	}
	if short := redactTicketKey("yuki:prod:browser:ticket:short"); short != "yuki:prod:browser:ticket:***" {
		t.Fatalf("unexpected short key redaction: %q", short)
	}
}

func TestEvictAssistantDoesNotBlockOnSlowWriter(t *testing.T) {
	registry := NewSessionRegistry(nil)
	slowDownstream := &lockedConn{}
	slowDownstream.mu.Lock() // Simulate pumpMessages blocked inside io.CopyBuffer holding write lock.
	defer slowDownstream.mu.Unlock()

	registry.Register(&ActiveSession{
		ID:          "slow-session",
		UserID:      "u-1",
		AssistantID: "assistant-slow",
		Mode:        "rfb",
		downstream:  slowDownstream,
		upstream:    &lockedConn{},
	})

	start := time.Now()
	evicted := registry.EvictAssistant("assistant-slow", "sandbox_paused")
	elapsed := time.Since(start)
	if evicted != 1 {
		t.Fatalf("expected 1 evicted session, got %d", evicted)
	}
	if elapsed > 200*time.Millisecond {
		t.Fatalf("EvictAssistant blocked for %v waiting on slow client mutex", elapsed)
	}
}

func TestOriginCheckAndSessionLimit(t *testing.T) {
	reqWithOrigin := func(origin string) *http.Request {
		r := httptest.NewRequest(http.MethodGet, "http://gateway.example.com/ws/rfb", nil)
		if origin != "" {
			r.Header.Set("Origin", origin)
		}
		return r
	}
	if !isAllowedWSOrigin(reqWithOrigin(""), "production", []string{"https://yuki.maltese.app"}) {
		t.Fatalf("native client without Origin should be allowed")
	}
	if !isAllowedWSOrigin(reqWithOrigin("tauri://localhost"), "production", []string{"https://yuki.maltese.app"}) {
		t.Fatalf("tauri desktop origin should be allowed")
	}
	if !isAllowedWSOrigin(reqWithOrigin("https://yuki.maltese.app"), "production", []string{"https://yuki.maltese.app"}) {
		t.Fatalf("configured origin should be allowed")
	}
	if isAllowedWSOrigin(reqWithOrigin("https://evil.example"), "production", []string{"https://yuki.maltese.app"}) {
		t.Fatalf("unlisted origin must be rejected in production")
	}
	if !isAllowedWSOrigin(reqWithOrigin("http://localhost:5173"), "development", nil) {
		t.Fatalf("localhost origin should be allowed in development")
	}

	// Enforce per-assistant session cap
	lookup := &memoryTicketLookup{tickets: map[string]ResolvedTicket{
		"tok-cap": {
			Token:           "tok-cap",
			UserID:          "u-cap",
			AssistantID:     "a-cap",
			SandboxID:       "s-cap",
			UpstreamBaseURL: "http://127.0.0.1:1",
			TrafficToken:    "tok",
			ExpiresAt:       time.Now().Add(time.Minute),
		},
	}}
	registry := NewSessionRegistry(nil)
	registry.Register(&ActiveSession{ID: "existing-1", AssistantID: "a-cap", downstream: &lockedConn{}, upstream: &lockedConn{}})

	gw := httptest.NewServer(NewGatewayMuxWithOptions(lookup, registry, RelayOptions{
		AppEnv:                  "development",
		MaxSessionsPerAssistant: 1,
	}, nil))
	defer gw.Close()

	wsBase := "ws" + strings.TrimPrefix(gw.URL, "http")
	conn, _, err := websocket.DefaultDialer.Dial(wsBase+"/ws/rfb?ticket=tok-cap", nil)
	if err != nil {
		t.Fatalf("dial failed: %v", err)
	}
	_, _, err = conn.ReadMessage()
	_ = conn.Close()
	var closeErr *websocket.CloseError
	if !isCloseCode(err, TooManySessionsCloseCode, &closeErr) {
		t.Fatalf("expected close code %d for session cap, got %v", TooManySessionsCloseCode, err)
	}
}

func isCloseCode(err error, code int, target **websocket.CloseError) bool {
	if err == nil {
		return false
	}
	ce, ok := err.(*websocket.CloseError)
	if !ok {
		return false
	}
	if target != nil {
		*target = ce
	}
	return ce.Code == code
}
