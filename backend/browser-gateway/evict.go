package main

import (
	"context"
	"encoding/json"
	"log/slog"
	"strings"
	"time"

	"github.com/redis/go-redis/v9"
)

type evictPayload struct {
	UserID      string `json:"userId"`
	AssistantID string `json:"assistantId"`
	Reason      string `json:"reason"`
}

// EvictSubscriber listens on Redis Pub/Sub channel yuki:{env}:browser:evict
// and immediately disconnects all active RFB/Control sockets for evicted assistants.
type EvictSubscriber struct {
	registry *SessionRegistry
	logger   *slog.Logger
}

func NewEvictSubscriber(registry *SessionRegistry, logger *slog.Logger) *EvictSubscriber {
	if logger == nil {
		logger = slog.Default()
	}
	return &EvictSubscriber{
		registry: registry,
		logger:   logger,
	}
}

func (s *EvictSubscriber) HandlePayload(raw []byte) int {
	trimmed := strings.TrimSpace(string(raw))
	if trimmed == "" {
		return 0
	}
	var msg evictPayload
	if err := json.Unmarshal([]byte(trimmed), &msg); err != nil {
		s.logger.Warn("ignoring malformed browser eviction message", "payload", trimmed, "err", err)
		return 0
	}
	if strings.TrimSpace(msg.AssistantID) == "" {
		return 0
	}
	reason := strings.TrimSpace(msg.Reason)
	if reason == "" {
		reason = "browser_evicted"
	}
	return s.registry.EvictAssistant(msg.AssistantID, reason)
}

// Run subscribes to the Redis eviction channel until ctx is cancelled,
// automatically reconnecting with exponential backoff if the subscription drops.
func (s *EvictSubscriber) Run(ctx context.Context, client *redis.Client, channel string) {
	backoff := 200 * time.Millisecond
	for {
		if ctx.Err() != nil {
			return
		}
		pubsub := client.Subscribe(ctx, channel)
		if _, err := pubsub.Receive(ctx); err != nil {
			_ = pubsub.Close()
			if ctx.Err() != nil {
				return
			}
			s.logger.Warn("redis eviction subscribe failed, retrying", "channel", channel, "err", err)
			select {
			case <-ctx.Done():
				return
			case <-time.After(backoff):
				if backoff < 5*time.Second {
					backoff *= 2
				}
			}
			continue
		}
		backoff = 200 * time.Millisecond
		s.logger.Info("subscribed to browser eviction channel", "channel", channel)

		ch := pubsub.Channel()
		for {
			select {
			case <-ctx.Done():
				_ = pubsub.Close()
				return
			case msg, ok := <-ch:
				if !ok {
					_ = pubsub.Close()
					goto reconnect
				}
				s.HandlePayload([]byte(msg.Payload))
			}
		}
	reconnect:
		s.logger.Warn("redis eviction channel closed, reconnecting", "channel", channel)
	}
}
