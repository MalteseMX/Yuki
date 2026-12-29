package main

import (
	"crypto/rand"
	"encoding/hex"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/gorilla/websocket"
)

type RelayMode struct {
	Name         string
	UpstreamPath string
	ReadLimit    int64
}

var (
	ModeRFB = RelayMode{
		Name:         "RFB",
		UpstreamPath: "/ws/rfb",
		ReadLimit:    4 * 1024 * 1024,
	}
	ModeControl = RelayMode{
		Name:         "CONTROL",
		UpstreamPath: "/ws/control",
		ReadLimit:    512 * 1024,
	}
)

const (
	relayBufferSize       = 32 * 1024
	writeDeadlineDuration = 15 * time.Second
	idleReadTimeout       = 10 * time.Minute
	upstreamDialTimeout   = 10 * time.Second
)

var relayBufPool = sync.Pool{
	New: func() any {
		buf := make([]byte, relayBufferSize)
		return &buf
	},
}

type RelayOptions struct {
	AppEnv                  string
	AllowedOrigins          []string
	MaxSessionsPerAssistant int
}

type RelayHandler struct {
	mode                    RelayMode
	lookup                  TicketLookup
	registry                *SessionRegistry
	upgrader                websocket.Upgrader
	dialer                  websocket.Dialer
	maxSessionsPerAssistant int
	logger                  *slog.Logger
}

func NewRelayHandler(mode RelayMode, lookup TicketLookup, registry *SessionRegistry, logger *slog.Logger) *RelayHandler {
	return NewRelayHandlerWithOptions(mode, lookup, registry, RelayOptions{AppEnv: "development"}, logger)
}

func NewRelayHandlerWithOptions(
	mode RelayMode,
	lookup TicketLookup,
	registry *SessionRegistry,
	opts RelayOptions,
	logger *slog.Logger,
) *RelayHandler {
	if logger == nil {
		logger = slog.Default()
	}
	maxSess := opts.MaxSessionsPerAssistant
	if maxSess <= 0 {
		maxSess = 6
	}
	return &RelayHandler{
		mode:                    mode,
		lookup:                  lookup,
		registry:                registry,
		maxSessionsPerAssistant: maxSess,
		upgrader: websocket.Upgrader{
			ReadBufferSize:  relayBufferSize,
			WriteBufferSize: relayBufferSize,
			CheckOrigin: func(r *http.Request) bool {
				return isAllowedWSOrigin(r, opts.AppEnv, opts.AllowedOrigins)
			},
		},
		dialer: websocket.Dialer{
			HandshakeTimeout: upstreamDialTimeout,
			ReadBufferSize:   relayBufferSize,
			WriteBufferSize:  relayBufferSize,
		},
		logger: logger,
	}
}

func isAllowedWSOrigin(r *http.Request, appEnv string, allowedOrigins []string) bool {
	origin := strings.TrimSpace(r.Header.Get("Origin"))
	// Native mobile/desktop WebSocket clients omit Origin.
	if origin == "" {
		return true
	}
	normalized := strings.TrimRight(strings.ToLower(origin), "/")
	// Always allow Tauri desktop WebView origins.
	if normalized == "tauri://localhost" || normalized == "http://tauri.localhost" || normalized == "https://tauri.localhost" {
		return true
	}
	for _, allowed := range allowedOrigins {
		cand := strings.TrimRight(strings.ToLower(strings.TrimSpace(allowed)), "/")
		if cand == "" {
			continue
		}
		if cand == "*" || cand == normalized {
			return true
		}
	}
	env := strings.ToLower(strings.TrimSpace(appEnv))
	isDev := env == "" || env == "development" || env == "dev" || env == "local" || env == "test"
	if isDev && len(allowedOrigins) == 0 {
		if parsed, err := url.Parse(normalized); err == nil {
			host := strings.ToLower(parsed.Hostname())
			if host == "localhost" || host == "127.0.0.1" || host == "::1" {
				return true
			}
			if r.Host != "" && strings.EqualFold(parsed.Host, r.Host) {
				return true
			}
		}
	}
	return false
}

func (h *RelayHandler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	rawDownstream, err := h.upgrader.Upgrade(w, r, nil)
	if err != nil {
		h.logger.Debug("websocket upgrade failed", "mode", h.mode.Name, "err", err)
		return
	}
	downstream := &lockedConn{conn: rawDownstream}

	ticketToken := r.URL.Query().Get("ticket")
	ticket, ok := h.lookup.Resolve(r.Context(), ticketToken)
	if !ok {
		downstream.writeClose(InvalidTicketCloseCode, "invalid_or_expired_ticket")
		return
	}

	if h.registry.AssistantSessionCount(ticket.AssistantID) >= h.maxSessionsPerAssistant {
		h.logger.Warn("assistant browser relay session limit reached",
			"assistantId", ticket.AssistantID,
			"limit", h.maxSessionsPerAssistant)
		downstream.writeClose(TooManySessionsCloseCode, "too_many_sessions")
		return
	}

	upstreamURL := ticket.UpstreamWSURL(h.mode.UpstreamPath)
	headers := http.Header{}
	headers.Set("X-Yuki-Sandbox-Token", ticket.TrafficToken)
	if ticket.E2BTrafficToken != "" {
		headers.Set("e2b-traffic-access-token", ticket.E2BTrafficToken)
	}

	rawUpstream, resp, err := h.dialer.DialContext(r.Context(), upstreamURL, headers)
	if resp != nil && resp.Body != nil {
		_ = resp.Body.Close()
	}
	if err != nil {
		h.logger.Warn("failed to connect upstream browser daemon",
			"uri", upstreamURL,
			"assistantId", ticket.AssistantID,
			"mode", h.mode.Name,
			"err", err)
		downstream.writeClose(UpstreamErrorCloseCode, "upstream_unreachable")
		return
	}
	upstream := &lockedConn{conn: rawUpstream}

	rawDownstream.SetReadLimit(h.mode.ReadLimit)
	rawUpstream.SetReadLimit(h.mode.ReadLimit)
	_ = rawDownstream.SetReadDeadline(time.Now().Add(idleReadTimeout))
	_ = rawUpstream.SetReadDeadline(time.Now().Add(idleReadTimeout))
	rawDownstream.SetPongHandler(func(string) error {
		return rawDownstream.SetReadDeadline(time.Now().Add(idleReadTimeout))
	})
	rawUpstream.SetPongHandler(func(string) error {
		return rawUpstream.SetReadDeadline(time.Now().Add(idleReadTimeout))
	})

	session := &ActiveSession{
		ID:          newSessionID(),
		UserID:      ticket.UserID,
		AssistantID: ticket.AssistantID,
		Mode:        h.mode.Name,
		downstream:  downstream,
		upstream:    upstream,
	}
	h.registry.Register(session)
	h.logger.Debug("connected browser relay session",
		"sessionId", session.ID,
		"assistantId", ticket.AssistantID,
		"mode", h.mode.Name,
		"upstream", upstreamURL)

	defer func() {
		h.registry.Unregister(session.ID)
		session.Close(websocket.CloseNormalClosure, "closed")
	}()

	var wg sync.WaitGroup
	wg.Add(2)

	// Downstream -> Upstream streaming pump (zero per-frame heap allocation)
	go func() {
		defer wg.Done()
		if err := pumpMessages(downstream, upstream, &h.registry.Metrics().BytesToUpstream); err != nil {
			h.logger.Debug("downstream->upstream relay ended", "sessionId", session.ID, "err", err)
		}
		h.registry.Unregister(session.ID)
		session.Close(websocket.CloseNormalClosure, "downstream_closed")
	}()

	// Upstream -> Downstream streaming pump
	go func() {
		defer wg.Done()
		if err := pumpMessages(upstream, downstream, &h.registry.Metrics().BytesToDownstream); err != nil {
			h.logger.Debug("upstream->downstream relay ended", "sessionId", session.ID, "err", err)
			h.registry.Unregister(session.ID)
			if isUnexpectedRelayError(err) {
				session.Close(UpstreamErrorCloseCode, "upstream_error")
				return
			}
		}
		h.registry.Unregister(session.ID)
		session.Close(websocket.CloseNormalClosure, "upstream_closed")
	}()

	wg.Wait()
}

// pumpMessages streams WebSocket message payloads directly from src to dst using
// pooled 32 KiB buffers without buffering entire RFB frames in heap memory.
func pumpMessages(src, dst *lockedConn, byteCounter *atomic.Int64) error {
	bufPtr := relayBufPool.Get().(*[]byte)
	buf := *bufPtr
	defer relayBufPool.Put(bufPtr)

	for {
		msgType, reader, err := src.conn.NextReader()
		if err != nil {
			return err
		}
		_ = src.conn.SetReadDeadline(time.Now().Add(idleReadTimeout))

		dst.mu.Lock()
		_ = dst.conn.SetWriteDeadline(time.Now().Add(writeDeadlineDuration))
		writer, err := dst.conn.NextWriter(msgType)
		if err != nil {
			dst.mu.Unlock()
			return err
		}
		n, copyErr := io.CopyBuffer(writer, reader, buf)
		closeErr := writer.Close()
		dst.mu.Unlock()

		if n > 0 && byteCounter != nil {
			byteCounter.Add(n)
		}
		if copyErr != nil {
			return copyErr
		}
		if closeErr != nil {
			return closeErr
		}
	}
}

func isUnexpectedRelayError(err error) bool {
	if err == nil {
		return false
	}
	return websocket.IsUnexpectedCloseError(
		err,
		websocket.CloseNormalClosure,
		websocket.CloseGoingAway,
		websocket.CloseNoStatusReceived,
		EvictCloseCode,
	)
}

func newSessionID() string {
	var b [12]byte
	_, _ = rand.Read(b[:])
	return hex.EncodeToString(b[:])
}
