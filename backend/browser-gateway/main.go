package main

import (
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
	"time"

	"github.com/redis/go-redis/v9"
)

type Config struct {
	Port                    string
	AppEnv                  string
	RedisHost               string
	RedisPort               string
	RedisPassword           string
	RedisDB                 int
	RedisTLS                bool
	RedisEvictEnabled       bool
	AllowedOrigins          []string
	MaxSessionsPerAssistant int
}

func LoadConfigFromEnv() Config {
	db, _ := strconv.Atoi(envOrDefault("REDIS_DB", "0"))
	maxSess, _ := strconv.Atoi(envOrDefault("YUKI_BROWSER_GATEWAY_MAX_SESSIONS_PER_ASSISTANT", "6"))
	if maxSess <= 0 {
		maxSess = 6
	}
	return Config{
		Port:                    envOrDefault("YUKI_BROWSER_GATEWAY_PORT", "8085"),
		AppEnv:                  envOrDefault("YUKI_APP_ENV", "development"),
		RedisHost:               envOrDefault("REDIS_HOST", "localhost"),
		RedisPort:               envOrDefault("REDIS_PORT", "6379"),
		RedisPassword:           os.Getenv("REDIS_PASSWORD"),
		RedisDB:                 db,
		RedisTLS:                parseBoolEnv("REDIS_TLS", false),
		RedisEvictEnabled:       parseBoolEnv("YUKI_BROWSER_GATEWAY_REDIS_EVICT_ENABLED", true),
		AllowedOrigins:          parseOriginsEnv(os.Getenv("YUKI_CORS_ALLOWED_ORIGINS")),
		MaxSessionsPerAssistant: maxSess,
	}
}

func parseOriginsEnv(raw string) []string {
	if strings.TrimSpace(raw) == "" {
		return nil
	}
	parts := strings.Split(raw, ",")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		if t := strings.TrimSpace(p); t != "" {
			out = append(out, t)
		}
	}
	return out
}

func NewGatewayMux(lookup TicketLookup, registry *SessionRegistry, logger *slog.Logger) *http.ServeMux {
	return NewGatewayMuxWithOptions(lookup, registry, RelayOptions{AppEnv: "development"}, logger)
}

func NewGatewayMuxWithOptions(lookup TicketLookup, registry *SessionRegistry, opts RelayOptions, logger *slog.Logger) *http.ServeMux {
	mux := http.NewServeMux()
	rfbHandler := NewRelayHandlerWithOptions(ModeRFB, lookup, registry, opts, logger)
	controlHandler := NewRelayHandlerWithOptions(ModeControl, lookup, registry, opts, logger)

	mux.Handle("/ws/rfb", rfbHandler)
	mux.Handle("/ws/control", controlHandler)

	mux.HandleFunc("/healthz", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{
			"status":         "ok",
			"activeSessions": registry.ActiveSessionCount(),
		})
	})

	mux.HandleFunc("/metrics", func(w http.ResponseWriter, r *http.Request) {
		m := registry.Metrics()
		w.Header().Set("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
		_, _ = fmt.Fprintf(w,
			"# HELP yuki_browser_gateway_active_sessions Currently active WebSocket relay sessions.\n"+
				"# TYPE yuki_browser_gateway_active_sessions gauge\n"+
				"yuki_browser_gateway_active_sessions %d\n"+
				"# HELP yuki_browser_gateway_connections_total Total WebSocket relay sessions established.\n"+
				"# TYPE yuki_browser_gateway_connections_total counter\n"+
				"yuki_browser_gateway_connections_total %d\n"+
				"# HELP yuki_browser_gateway_evictions_total Total WebSocket relay sessions evicted via Redis Pub/Sub.\n"+
				"# TYPE yuki_browser_gateway_evictions_total counter\n"+
				"yuki_browser_gateway_evictions_total %d\n"+
				"# HELP yuki_browser_gateway_bytes_relayed_total Total bytes relayed between clients and sandbox daemons.\n"+
				"# TYPE yuki_browser_gateway_bytes_relayed_total counter\n"+
				"yuki_browser_gateway_bytes_relayed_total{direction=\"upstream\"} %d\n"+
				"yuki_browser_gateway_bytes_relayed_total{direction=\"downstream\"} %d\n",
			registry.ActiveSessionCount(),
			m.TotalConnections.Load(),
			m.TotalEvictions.Load(),
			m.BytesToUpstream.Load(),
			m.BytesToDownstream.Load(),
		)
	})

	return mux
}

func main() {
	logger := slog.New(slog.NewJSONHandler(os.Stdout, &slog.HandlerOptions{
		Level: parseLogLevel(os.Getenv("YUKI_LOG_LEVEL")),
	}))
	slog.SetDefault(logger)

	cfg := LoadConfigFromEnv()
	keys, err := NewRedisKeys(cfg.AppEnv)
	if err != nil {
		logger.Error("invalid YUKI_APP_ENV", "env", cfg.AppEnv, "err", err)
		os.Exit(1)
	}

	redisOpts := &redis.Options{
		Addr:         cfg.RedisHost + ":" + cfg.RedisPort,
		Password:     cfg.RedisPassword,
		DB:           cfg.RedisDB,
		DialTimeout:  5 * time.Second,
		ReadTimeout:  5 * time.Second,
		WriteTimeout: 5 * time.Second,
		PoolSize:     64,
	}
	if cfg.RedisTLS {
		redisOpts.TLSConfig = &tls.Config{MinVersion: tls.VersionTLS12}
	}
	rdb := redis.NewClient(redisOpts)
	defer func() { _ = rdb.Close() }()

	registry := NewSessionRegistry(logger)
	lookup := NewRedisTicketLookup(rdb, keys, time.Now, logger)
	evictSub := NewEvictSubscriber(registry, logger)

	rootCtx, stopSignals := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stopSignals()

	if cfg.RedisEvictEnabled {
		go evictSub.Run(rootCtx, rdb, keys.BrowserEvictChannel())
	}

	srv := &http.Server{
		Addr: ":" + cfg.Port,
		Handler: NewGatewayMuxWithOptions(lookup, registry, RelayOptions{
			AppEnv:                  cfg.AppEnv,
			AllowedOrigins:          cfg.AllowedOrigins,
			MaxSessionsPerAssistant: cfg.MaxSessionsPerAssistant,
		}, logger),
		ReadHeaderTimeout: 10 * time.Second,
	}

	go func() {
		<-rootCtx.Done()
		logger.Info("shutting down yuki-browser-gateway")
		registry.CloseAll("gateway_shutdown")
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		_ = srv.Shutdown(shutdownCtx)
	}()

	logger.Info("yuki-browser-gateway listening",
		"addr", srv.Addr,
		"env", cfg.AppEnv,
		"redis", redisOpts.Addr,
		"redisEvictEnabled", cfg.RedisEvictEnabled)

	if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
		logger.Error("server exited with error", "err", err)
		os.Exit(1)
	}
}

func envOrDefault(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

func parseBoolEnv(key string, fallback bool) bool {
	v := strings.TrimSpace(os.Getenv(key))
	if v == "" {
		return fallback
	}
	parsed, err := strconv.ParseBool(v)
	if err != nil {
		return fallback
	}
	return parsed
}

func parseLogLevel(raw string) slog.Level {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "debug":
		return slog.LevelDebug
	case "warn", "warning":
		return slog.LevelWarn
	case "error":
		return slog.LevelError
	default:
		return slog.LevelInfo
	}
}
