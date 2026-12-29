package main

import (
	"log/slog"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/gorilla/websocket"
)

const (
	EvictCloseCode           = 4001
	InvalidTicketCloseCode   = 4401
	TooManySessionsCloseCode = 4429
	UpstreamErrorCloseCode   = 4502
	closeWriteTimeout        = 2 * time.Second
)

// lockedConn serializes concurrent writes (data frames vs control/close frames)
// on a single gorilla/websocket Conn while allowing lock-free concurrent reads.
type lockedConn struct {
	conn *websocket.Conn
	mu   sync.Mutex
}

func (c *lockedConn) interrupt() {
	if c == nil || c.conn == nil {
		return
	}
	now := time.Now()
	_ = c.conn.SetReadDeadline(now)
	_ = c.conn.SetWriteDeadline(now)
}

func (c *lockedConn) writeClose(code int, reason string) {
	if c == nil || c.conn == nil {
		return
	}
	c.interrupt()
	c.mu.Lock()
	_ = c.conn.WriteControl(
		websocket.CloseMessage,
		websocket.FormatCloseMessage(code, reason),
		time.Now().Add(closeWriteTimeout),
	)
	_ = c.conn.Close()
	c.mu.Unlock()
}

type ActiveSession struct {
	ID          string
	UserID      string
	AssistantID string
	Mode        string
	downstream  *lockedConn
	upstream    *lockedConn
	closeOnce   sync.Once
}

func (s *ActiveSession) Close(downstreamCode int, reason string) {
	s.closeOnce.Do(func() {
		if reason == "" {
			reason = "closed"
		}
		if len(reason) > 100 {
			reason = reason[:100]
		}
		// Interrupt both sides first so any pumpMessages holding the opposite mutex exits immediately.
		s.downstream.interrupt()
		s.upstream.interrupt()
		s.downstream.writeClose(downstreamCode, reason)
		s.upstream.writeClose(websocket.CloseNormalClosure, reason)
	})
}

type GatewayMetrics struct {
	TotalConnections  atomic.Int64
	TotalEvictions    atomic.Int64
	BytesToUpstream   atomic.Int64
	BytesToDownstream atomic.Int64
}

// SessionRegistry tracks active client-to-sandbox WebSocket relay sessions
// so Redis Pub/Sub eviction events immediately disconnect all sockets for an assistant.
type SessionRegistry struct {
	mu          sync.RWMutex
	byID        map[string]*ActiveSession
	byAssistant map[string]map[string]struct{}
	metrics     GatewayMetrics
	logger      *slog.Logger
}

func NewSessionRegistry(logger *slog.Logger) *SessionRegistry {
	if logger == nil {
		logger = slog.Default()
	}
	return &SessionRegistry{
		byID:        make(map[string]*ActiveSession),
		byAssistant: make(map[string]map[string]struct{}),
		logger:      logger,
	}
}

func (r *SessionRegistry) Register(s *ActiveSession) {
	r.mu.Lock()
	r.byID[s.ID] = s
	set := r.byAssistant[s.AssistantID]
	if set == nil {
		set = make(map[string]struct{})
		r.byAssistant[s.AssistantID] = set
	}
	set[s.ID] = struct{}{}
	r.mu.Unlock()
	r.metrics.TotalConnections.Add(1)
}

func (r *SessionRegistry) Unregister(sessionID string) *ActiveSession {
	if sessionID == "" {
		return nil
	}
	r.mu.Lock()
	removed, ok := r.byID[sessionID]
	if ok {
		delete(r.byID, sessionID)
		if set := r.byAssistant[removed.AssistantID]; set != nil {
			delete(set, sessionID)
			if len(set) == 0 {
				delete(r.byAssistant, removed.AssistantID)
			}
		}
	}
	r.mu.Unlock()
	return removed
}

func (r *SessionRegistry) EvictAssistant(assistantID, reason string) int {
	assistantID = strings.TrimSpace(assistantID)
	if assistantID == "" {
		return 0
	}
	safeReason := strings.TrimSpace(reason)
	if safeReason == "" {
		safeReason = "browser_evicted"
	}
	if len(safeReason) > 100 {
		safeReason = safeReason[:100]
	}

	r.mu.Lock()
	ids := r.byAssistant[assistantID]
	delete(r.byAssistant, assistantID)
	var sessions []*ActiveSession
	for id := range ids {
		if s, ok := r.byID[id]; ok {
			delete(r.byID, id)
			sessions = append(sessions, s)
		}
	}
	r.mu.Unlock()

	for _, s := range sessions {
		go s.Close(EvictCloseCode, safeReason)
	}
	if len(sessions) > 0 {
		r.metrics.TotalEvictions.Add(int64(len(sessions)))
		r.logger.Info("evicted browser relay sessions",
			"count", len(sessions),
			"assistantId", assistantID,
			"reason", safeReason)
	}
	return len(sessions)
}

func (r *SessionRegistry) CloseAll(reason string) int {
	r.mu.Lock()
	sessions := make([]*ActiveSession, 0, len(r.byID))
	for _, s := range r.byID {
		sessions = append(sessions, s)
	}
	r.byID = make(map[string]*ActiveSession)
	r.byAssistant = make(map[string]map[string]struct{})
	r.mu.Unlock()

	for _, s := range sessions {
		go s.Close(websocket.CloseGoingAway, reason)
	}
	return len(sessions)
}

func (r *SessionRegistry) ActiveSessionCount() int {
	r.mu.RLock()
	n := len(r.byID)
	r.mu.RUnlock()
	return n
}

func (r *SessionRegistry) AssistantSessionCount(assistantID string) int {
	r.mu.RLock()
	n := len(r.byAssistant[assistantID])
	r.mu.RUnlock()
	return n
}

func (r *SessionRegistry) Metrics() *GatewayMetrics {
	return &r.metrics
}
