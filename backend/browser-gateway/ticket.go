package main

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"strings"
	"time"

	"github.com/redis/go-redis/v9"
)

type ResolvedTicket struct {
	Token           string
	UserID          string
	AssistantID     string
	SandboxID       string
	ExternalID      string
	UpstreamBaseURL string
	TrafficToken    string
	E2BTrafficToken string
	ExpiresAt       time.Time
}

func (t ResolvedTicket) IsExpired(now time.Time) bool {
	return !t.ExpiresAt.After(now)
}

// UpstreamWSURL converts http(s)://host:port or ws(s)://host:port into an upstream
// WebSocket URL for the requested daemon endpoint (/ws/rfb or /ws/control).
func (t ResolvedTicket) UpstreamWSURL(endpointPath string) string {
	base := strings.TrimRight(strings.TrimSpace(t.UpstreamBaseURL), "/")
	switch {
	case strings.HasPrefix(base, "https://"):
		base = "wss://" + strings.TrimPrefix(base, "https://")
	case strings.HasPrefix(base, "http://"):
		base = "ws://" + strings.TrimPrefix(base, "http://")
	case !strings.HasPrefix(base, "ws://") && !strings.HasPrefix(base, "wss://"):
		base = "ws://" + base
	}
	if !strings.HasPrefix(endpointPath, "/") {
		endpointPath = "/" + endpointPath
	}
	return base + endpointPath
}

type TicketLookup interface {
	Resolve(ctx context.Context, token string) (ResolvedTicket, bool)
}

type RedisKeys struct {
	prefix string
}

func NewRedisKeys(env string) (RedisKeys, error) {
	seg, err := validateSegment(env, "environment")
	if err != nil {
		return RedisKeys{}, err
	}
	return RedisKeys{prefix: "yuki:" + seg + ":"}, nil
}

func (k RedisKeys) BrowserTicket(token string) (string, error) {
	seg, err := validateSegment(token, "token")
	if err != nil {
		return "", err
	}
	return k.prefix + "browser:ticket:" + seg, nil
}

func (k RedisKeys) BrowserEvictChannel() string {
	return k.prefix + "browser:evict"
}

func validateSegment(raw, name string) (string, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return "", fmt.Errorf("%s must not be blank", name)
	}
	if strings.ContainsRune(trimmed, ':') {
		return "", fmt.Errorf("%s must not contain ':'", name)
	}
	for _, r := range trimmed {
		if r == ' ' || r == '\t' || r == '\n' || r == '\r' {
			return "", fmt.Errorf("%s must not contain whitespace", name)
		}
	}
	return trimmed, nil
}

type RedisTicketLookup struct {
	client *redis.Client
	keys   RedisKeys
	now    func() time.Time
	logger *slog.Logger
}

func NewRedisTicketLookup(client *redis.Client, keys RedisKeys, now func() time.Time, logger *slog.Logger) *RedisTicketLookup {
	if now == nil {
		now = time.Now
	}
	if logger == nil {
		logger = slog.Default()
	}
	return &RedisTicketLookup{
		client: client,
		keys:   keys,
		now:    now,
		logger: logger,
	}
}

func (l *RedisTicketLookup) Resolve(ctx context.Context, token string) (ResolvedTicket, bool) {
	key, err := l.keys.BrowserTicket(token)
	if err != nil {
		return ResolvedTicket{}, false
	}

	redactedKey := redactTicketKey(key)
	entries, err := l.client.HGetAll(ctx, key).Result()
	if err != nil {
		if !errors.Is(err, redis.Nil) {
			l.logger.Warn("redis ticket lookup failed", "key", redactedKey, "err", err)
		}
		return ResolvedTicket{}, false
	}
	if len(entries) == 0 {
		return ResolvedTicket{}, false
	}

	userID := strings.TrimSpace(entries["userId"])
	assistantID := strings.TrimSpace(entries["assistantId"])
	sandboxID := strings.TrimSpace(entries["sandboxId"])
	externalID := strings.TrimSpace(entries["externalId"])
	upstreamBase := strings.TrimSpace(entries["upstreamBaseUrl"])
	trafficToken := strings.TrimSpace(entries["trafficToken"])
	e2bTrafficToken := strings.TrimSpace(entries["e2bTrafficToken"])
	expiresRaw := strings.TrimSpace(entries["expiresAt"])

	if userID == "" || assistantID == "" || sandboxID == "" || upstreamBase == "" || trafficToken == "" || expiresRaw == "" {
		l.logger.Warn("malformed browser ticket hash: missing required fields", "key", redactedKey)
		return ResolvedTicket{}, false
	}

	expiresAt, err := time.Parse(time.RFC3339Nano, expiresRaw)
	if err != nil {
		l.logger.Warn("malformed browser ticket expiresAt", "key", redactedKey, "expiresAt", expiresRaw, "err", err)
		return ResolvedTicket{}, false
	}

	ticket := ResolvedTicket{
		Token:           strings.TrimSpace(token),
		UserID:          userID,
		AssistantID:     assistantID,
		SandboxID:       sandboxID,
		ExternalID:      externalID,
		UpstreamBaseURL: upstreamBase,
		TrafficToken:    trafficToken,
		E2BTrafficToken: e2bTrafficToken,
		ExpiresAt:       expiresAt,
	}
	if ticket.IsExpired(l.now()) {
		return ResolvedTicket{}, false
	}
	return ticket, true
}

func redactTicketKey(key string) string {
	idx := strings.LastIndexByte(key, ':')
	if idx < 0 || idx+1 >= len(key) {
		return "***"
	}
	prefix := key[:idx+1]
	token := key[idx+1:]
	if len(token) <= 6 {
		return prefix + "***"
	}
	return prefix + token[:6] + "…"
}
