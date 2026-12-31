package main

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"flag"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/gorilla/websocket"
)

const (
	sandboxTokenHeader = "X-Yuki-Sandbox-Token"
	wsWriteTimeout     = 10 * time.Second
	rfbMaxMessageBytes = 32 * 1024 * 1024
	ctrlMaxMessageSize = 1 * 1024 * 1024
)

var wsUpgrader = websocket.Upgrader{
	ReadBufferSize:  32 * 1024,
	WriteBufferSize: 32 * 1024,
	CheckOrigin: func(_ *http.Request) bool {
		return true
	},
}

// TextInjector injects UTF-8/CJK text into the active Chromium X11 window inside the browser sandbox.
type TextInjector func(ctx context.Context, text string) error

// ClipboardReader reads the current X11 clipboard text inside the browser sandbox.
type ClipboardReader func(ctx context.Context) (string, error)

type DaemonConfig struct {
	ListenAddr          string
	VNCAddr             string
	CDPURL              string
	WorkspaceDir        string
	TrafficToken        string
	TrafficTokenFile    string
	AllowInsecureNoAuth bool
	AllowPrivateNav     bool
	Display             string
	ClipboardPollFreq   time.Duration
	InjectText          TextInjector
	ReadClipboard       ClipboardReader
	ChromiumManager     *ChromiumManager
}

type controlMessage struct {
	Type     string       `json:"type"`
	Text     string       `json:"text,omitempty"`
	Action   string       `json:"action,omitempty"`
	URL      string       `json:"url,omitempty"`
	TargetID string       `json:"targetId,omitempty"`
	Title    string       `json:"title,omitempty"`
	Tabs     []BrowserTab `json:"tabs,omitempty"`
	Error    string       `json:"error,omitempty"`
}

func newDaemonMux(cfg DaemonConfig) http.Handler {
	handler, _ := newDaemonHandler(cfg)
	return handler
}

func newDaemonHandler(cfg DaemonConfig) (http.Handler, *CDPController) {
	if cfg.VNCAddr == "" {
		cfg.VNCAddr = "127.0.0.1:5900"
	}
	if cfg.CDPURL == "" {
		cfg.CDPURL = "http://127.0.0.1:9222"
	}
	if cfg.WorkspaceDir == "" {
		cfg.WorkspaceDir = "/workspace"
	}
	if cfg.ClipboardPollFreq <= 0 {
		cfg.ClipboardPollFreq = 800 * time.Millisecond
	}
	customInject := cfg.InjectText != nil
	if cfg.InjectText == nil {
		cfg.InjectText = defaultX11TextInjector(cfg.Display)
	}
	if cfg.ReadClipboard == nil {
		cfg.ReadClipboard = defaultX11ClipboardReader(cfg.Display)
	}

	cdp := NewCDPControllerWithOptions(cfg.CDPURL, cfg.WorkspaceDir, cfg.AllowPrivateNav)
	mux := http.NewServeMux()

	mux.HandleFunc("/healthz", func(w http.ResponseWriter, r *http.Request) {
		ctx, cancel := context.WithTimeout(r.Context(), 1*time.Second)
		defer cancel()
		writeJSON(w, http.StatusOK, map[string]any{
			"status":   "ok",
			"cdpReady": cdp.IsReady(ctx),
		})
	})

	// Managed Chromium stop/start endpoints for clean Restic profile backup & restore
	mux.HandleFunc("/internal/chromium/stop", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			writeJSONError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		if r.Method != http.MethodPost {
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
			return
		}
		cdp.Close()
		if cfg.ChromiumManager != nil {
			if err := cfg.ChromiumManager.Stop(r.Context()); err != nil {
				writeJSONError(w, http.StatusInternalServerError, err.Error())
				return
			}
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "managed": cfg.ChromiumManager.Enabled()})
	})

	mux.HandleFunc("/internal/chromium/start", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			writeJSONError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		if r.Method != http.MethodPost {
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
			return
		}
		if cfg.ChromiumManager != nil {
			if err := cfg.ChromiumManager.Start(r.Context()); err != nil {
				writeJSONError(w, http.StatusBadGateway, err.Error())
				return
			}
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "managed": cfg.ChromiumManager.Enabled()})
	})

	// Visual browser stream (RFB VNC binary frames)
	mux.HandleFunc("/ws/rfb", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		handleRFB(w, r, cfg.VNCAddr)
	})

	// UTF-8/CJK IME injection, clipboard sync, and lightweight HUD navigation channel
	mux.HandleFunc("/ws/control", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		handleControl(w, r, cfg, cdp, customInject)
	})

	// Browser-only CDP control endpoints
	mux.HandleFunc("/api/browser/tabs", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			writeJSONError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		if r.Method != http.MethodGet {
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
			return
		}
		tabs, err := cdp.ListTabs(r.Context())
		if err != nil {
			writeJSONError(w, http.StatusBadGateway, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"tabs": tabs})
	})

	mux.HandleFunc("/api/browser/navigate", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			writeJSONError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		if r.Method != http.MethodPost {
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
			return
		}
		var req BrowserNavigateRequest
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeJSONError(w, http.StatusBadRequest, "invalid json: "+err.Error())
			return
		}
		res, err := cdp.Navigate(r.Context(), req)
		if err != nil {
			if strings.Contains(err.Error(), "blocked") || strings.Contains(err.Error(), "invalid url") {
				writeJSONError(w, http.StatusBadRequest, err.Error())
				return
			}
			writeJSONError(w, http.StatusBadGateway, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, res)
	})

	mux.HandleFunc("/api/browser/snapshot", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			writeJSONError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		if r.Method != http.MethodPost {
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
			return
		}
		var req BrowserSnapshotRequest
		_ = json.NewDecoder(r.Body).Decode(&req)
		res, err := cdp.Snapshot(r.Context(), req)
		if err != nil {
			writeJSONError(w, http.StatusBadGateway, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, res)
	})

	mux.HandleFunc("/api/browser/act", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			writeJSONError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		if r.Method != http.MethodPost {
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
			return
		}
		var req BrowserActRequest
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeJSONError(w, http.StatusBadRequest, "invalid json: "+err.Error())
			return
		}
		res, err := cdp.Act(r.Context(), req)
		if err != nil {
			writeJSONError(w, http.StatusBadRequest, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, res)
	})

	mux.HandleFunc("/api/browser/eval", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			writeJSONError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		if r.Method != http.MethodPost {
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
			return
		}
		var req BrowserEvalRequest
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeJSONError(w, http.StatusBadRequest, "invalid json: "+err.Error())
			return
		}
		res, err := cdp.Eval(r.Context(), req)
		if err != nil {
			writeJSONError(w, http.StatusBadGateway, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, res)
	})

	// Shell data-processing execution inside /workspace
	mux.HandleFunc("/api/shell/exec", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			writeJSONError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		if r.Method != http.MethodPost {
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
			return
		}
		var req ShellExecRequest
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeJSONError(w, http.StatusBadRequest, "invalid json: "+err.Error())
			return
		}
		res, err := runShellCommand(r.Context(), cfg.WorkspaceDir, req)
		if err != nil {
			writeJSONError(w, http.StatusBadRequest, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, res)
	})

	// Workspace file read/write endpoint for unified E2B & local/Docker workspace sync
	mux.HandleFunc("/api/files", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg) {
			writeJSONError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		targetPath, err := resolveSafeWorkspaceFile(cfg.WorkspaceDir, r.URL.Query().Get("path"))
		if err != nil {
			writeJSONError(w, http.StatusBadRequest, err.Error())
			return
		}
		switch r.Method {
		case http.MethodGet:
			data, err := os.ReadFile(targetPath)
			if err != nil {
				if os.IsNotExist(err) {
					writeJSONError(w, http.StatusNotFound, "file not found")
					return
				}
				writeJSONError(w, http.StatusInternalServerError, err.Error())
				return
			}
			w.Header().Set("Content-Type", "application/octet-stream")
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write(data)
		case http.MethodPost, http.MethodPut:
			body, err := io.ReadAll(io.LimitReader(r.Body, maxFileBytes+1))
			if err != nil {
				writeJSONError(w, http.StatusBadRequest, err.Error())
				return
			}
			if len(body) > maxFileBytes {
				writeJSONError(w, http.StatusRequestEntityTooLarge, "file exceeds 16 MiB limit")
				return
			}
			if err := os.MkdirAll(filepath.Dir(targetPath), 0o755); err != nil {
				writeJSONError(w, http.StatusInternalServerError, err.Error())
				return
			}
			if err := os.WriteFile(targetPath, body, 0o644); err != nil {
				writeJSONError(w, http.StatusInternalServerError, err.Error())
				return
			}
			writeJSON(w, http.StatusOK, map[string]any{"ok": true, "sizeBytes": len(body)})
		default:
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		}
	})

	return mux, cdp
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeJSONError(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]any{"error": msg})
}

func resolveExpectedTrafficToken(cfg DaemonConfig) string {
	if path := strings.TrimSpace(cfg.TrafficTokenFile); path != "" {
		if raw, err := os.ReadFile(path); err == nil {
			if tok := strings.TrimSpace(string(raw)); tok != "" {
				return tok
			}
		}
	}
	return strings.TrimSpace(cfg.TrafficToken)
}

func authorized(r *http.Request, cfg DaemonConfig) bool {
	expected := resolveExpectedTrafficToken(cfg)
	if expected == "" {
		return cfg.AllowInsecureNoAuth
	}
	got := strings.TrimSpace(r.Header.Get(sandboxTokenHeader))
	if got == "" {
		got = strings.TrimSpace(r.URL.Query().Get("token"))
	}
	return len(got) == len(expected) && subtle.ConstantTimeCompare([]byte(got), []byte(expected)) == 1
}

func handleRFB(w http.ResponseWriter, r *http.Request, vncAddr string) {
	tcpConn, err := net.DialTimeout("tcp", vncAddr, 5*time.Second)
	if err != nil {
		http.Error(w, "vnc backend unavailable", http.StatusBadGateway)
		return
	}
	defer tcpConn.Close()

	ws, err := wsUpgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	defer ws.Close()
	ws.SetReadLimit(rfbMaxMessageBytes)

	done := make(chan struct{}, 2)

	// TCP (Xvnc :5900) -> WebSocket Binary Frames
	go func() {
		defer func() { done <- struct{}{} }()
		buf := make([]byte, 32*1024)
		for {
			n, err := tcpConn.Read(buf)
			if n > 0 {
				_ = ws.SetWriteDeadline(time.Now().Add(wsWriteTimeout))
				if werr := ws.WriteMessage(websocket.BinaryMessage, buf[:n]); werr != nil {
					return
				}
			}
			if err != nil {
				return
			}
		}
	}()

	// WebSocket Binary Frames -> TCP (Xvnc :5900)
	go func() {
		defer func() { done <- struct{}{} }()
		for {
			msgType, payload, err := ws.ReadMessage()
			if err != nil {
				return
			}
			if msgType == websocket.BinaryMessage || msgType == websocket.TextMessage {
				if _, werr := tcpConn.Write(payload); werr != nil {
					return
				}
			}
		}
	}()

	<-done
}

func handleControl(w http.ResponseWriter, r *http.Request, cfg DaemonConfig, cdp *CDPController, customInject bool) {
	ws, err := wsUpgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	defer ws.Close()
	ws.SetReadLimit(ctrlMaxMessageSize)

	var writeMu sync.Mutex
	writeText := func(payload []byte) error {
		writeMu.Lock()
		defer writeMu.Unlock()
		_ = ws.SetWriteDeadline(time.Now().Add(wsWriteTimeout))
		return ws.WriteMessage(websocket.TextMessage, payload)
	}

	var clipMu sync.Mutex
	var lastInjected string

	ctx, cancel := context.WithCancel(r.Context())
	defer cancel()

	// Poll X11 clipboard and notify client on changes (skipping echo from X11 fallback inject_text).
	go func() {
		ticker := time.NewTicker(cfg.ClipboardPollFreq)
		defer ticker.Stop()
		var lastText string
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				text, err := cfg.ReadClipboard(ctx)
				if err != nil || text == "" || text == lastText {
					continue
				}
				clipMu.Lock()
				isEcho := lastInjected != "" && text == lastInjected
				if isEcho {
					lastInjected = ""
				}
				clipMu.Unlock()
				lastText = text
				if isEcho {
					continue
				}
				encoded, err := json.Marshal(controlMessage{Type: "clipboard_changed", Text: text})
				if err != nil {
					continue
				}
				if err := writeText(encoded); err != nil {
					cancel()
					return
				}
			}
		}
	}()

	sendState := func() {
		tabs, err := cdp.ListTabs(ctx)
		if err != nil {
			return
		}
		var activeURL, activeTitle string
		for _, t := range tabs {
			if t.Active {
				activeURL = t.URL
				activeTitle = t.Title
				break
			}
		}
		encoded, err := json.Marshal(controlMessage{
			Type:  "browser_state",
			URL:   activeURL,
			Title: activeTitle,
			Tabs:  tabs,
		})
		if err == nil {
			_ = writeText(encoded)
		}
	}

	for {
		msgType, payload, err := ws.ReadMessage()
		if err != nil {
			if !websocket.IsCloseError(err, websocket.CloseNormalClosure, websocket.CloseGoingAway) && !errors.Is(err, io.EOF) {
				log.Printf("control ws closed: %v", err)
			}
			return
		}
		if msgType != websocket.TextMessage {
			continue
		}
		var msg controlMessage
		if err := json.Unmarshal(payload, &msg); err != nil {
			continue
		}
		switch msg.Type {
		case "ping":
			_ = writeText([]byte(`{"type":"pong"}`))
		case "inject_text":
			if msg.Text != "" {
				// Prefer CDP Input.insertText so we never clobber the X11 clipboard or echo it back;
				// fall back to configured/X11 injector when CDP is unavailable or custom injector is provided.
				if !customInject {
					if err := cdp.InsertTextActive(ctx, msg.Text); err == nil {
						continue
					}
				}
				clipMu.Lock()
				lastInjected = msg.Text
				clipMu.Unlock()
				if err := cfg.InjectText(ctx, msg.Text); err != nil {
					log.Printf("inject_text failed: %v", err)
				}
			}
		case "get_state":
			sendState()
		case "nav":
			res, err := cdp.Navigate(ctx, BrowserNavigateRequest{
				Action:   msg.Action,
				URL:      msg.URL,
				TargetID: msg.TargetID,
			})
			if err != nil {
				encoded, _ := json.Marshal(controlMessage{Type: "nav_error", Error: err.Error()})
				_ = writeText(encoded)
			} else {
				encoded, _ := json.Marshal(controlMessage{
					Type:  "browser_state",
					URL:   res.URL,
					Title: res.Title,
					Tabs:  res.Tabs,
				})
				_ = writeText(encoded)
			}
		}
	}
}

func defaultX11TextInjector(display string) TextInjector {
	if display == "" {
		display = ":99"
	}
	return func(ctx context.Context, text string) error {
		copyCmd := exec.CommandContext(ctx, "xclip", "-selection", "clipboard", "-i")
		copyCmd.Env = append(os.Environ(), "DISPLAY="+display)
		copyCmd.Stdin = strings.NewReader(text)
		if err := copyCmd.Run(); err != nil {
			return err
		}
		pasteCmd := exec.CommandContext(ctx, "xdotool", "key", "--clearmodifiers", "ctrl+v")
		pasteCmd.Env = append(os.Environ(), "DISPLAY="+display)
		return pasteCmd.Run()
	}
}

func defaultX11ClipboardReader(display string) ClipboardReader {
	if display == "" {
		display = ":99"
	}
	return func(ctx context.Context) (string, error) {
		cmd := exec.CommandContext(ctx, "xclip", "-selection", "clipboard", "-o")
		cmd.Env = append(os.Environ(), "DISPLAY="+display)
		out, err := cmd.Output()
		if err != nil {
			return "", err
		}
		return string(out), nil
	}
}

func main() {
	listenAddr := flag.String("listen", envOrDefault("YUKI_DAEMON_LISTEN", ":6080"), "HTTP/WS listen address")
	vncAddr := flag.String("vnc", envOrDefault("YUKI_VNC_ADDR", "127.0.0.1:5900"), "Xvnc TCP address")
	cdpURL := flag.String("cdp", envOrDefault("YUKI_CDP_URL", "http://127.0.0.1:9222"), "Chromium CDP base URL")
	workspaceDir := flag.String("workspace", envOrDefault("YUKI_WORKSPACE_DIR", "/workspace"), "Workspace directory for shell execution")
	display := flag.String("display", envOrDefault("DISPLAY", ":99"), "X11 display")
	trafficTokenFile := flag.String("traffic-token-file", envOrDefault("YUKI_TRAFFIC_TOKEN_FILE", "/home/user/.yuki-traffic-token"), "Optional file holding live traffic token (reloaded per request for E2B snapshot boot)")
	allowInsecureNoAuth := flag.Bool("allow-insecure-no-auth", false, "Allow unauthenticated access when YUKI_TRAFFIC_TOKEN is unset (dev only)")
	allowPrivateNav := flag.Bool("allow-private-nav", strings.EqualFold(os.Getenv("YUKI_ALLOW_PRIVATE_NAV"), "true"), "Allow navigating to loopback/private IP addresses (dev only)")
	manageChromium := flag.Bool("manage-chromium", false, "Supervise Chromium lifecycle inside daemon")
	chromeProfile := flag.String("chrome-profile", envOrDefault("YUKI_CHROME_PROFILE_DIR", "/home/user/.chrome-profile"), "Chromium user data dir when managed")
	screenWidth := flag.String("screen-width", envOrDefault("YUKI_SCREEN_WIDTH", "1440"), "Chromium window width")
	screenHeight := flag.String("screen-height", envOrDefault("YUKI_SCREEN_HEIGHT", "900"), "Chromium window height")
	flag.Parse()

	cdpPort := envOrDefault("YUKI_CDP_PORT", "9222")
	chromiumMgr := NewChromiumManager(ChromiumManagerConfig{
		Enabled:      *manageChromium,
		Display:      *display,
		CDPPort:      cdpPort,
		CDPURL:       *cdpURL,
		ProfileDir:   *chromeProfile,
		ScreenWidth:  *screenWidth,
		ScreenHeight: *screenHeight,
	})
	if chromiumMgr.Enabled() {
		startCtx, startCancel := context.WithTimeout(context.Background(), 25*time.Second)
		if err := chromiumMgr.Start(startCtx); err != nil {
			log.Printf("warning: initial managed chromium startup did not become ready: %v", err)
		}
		startCancel()
	}

	cfg := DaemonConfig{
		ListenAddr:          *listenAddr,
		VNCAddr:             *vncAddr,
		CDPURL:              *cdpURL,
		WorkspaceDir:        *workspaceDir,
		TrafficToken:        os.Getenv("YUKI_TRAFFIC_TOKEN"),
		TrafficTokenFile:    *trafficTokenFile,
		AllowInsecureNoAuth: *allowInsecureNoAuth,
		AllowPrivateNav:     *allowPrivateNav,
		Display:             *display,
		ChromiumManager:     chromiumMgr,
	}

	if resolveExpectedTrafficToken(cfg) == "" {
		if cfg.AllowInsecureNoAuth {
			log.Printf("WARNING: YUKI_TRAFFIC_TOKEN is empty and --allow-insecure-no-auth is enabled; all endpoints are unauthenticated")
		} else {
			log.Printf("WARNING: YUKI_TRAFFIC_TOKEN is empty; daemon is running fail-closed until %s is populated (all endpoints except /healthz return 401)", cfg.TrafficTokenFile)
		}
	}

	handler, cdp := newDaemonHandler(cfg)
	server := &http.Server{
		Addr:              cfg.ListenAddr,
		Handler:           handler,
		ReadHeaderTimeout: 10 * time.Second,
	}

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGINT, syscall.SIGTERM)

	go func() {
		log.Printf("yuki browser sandbox daemon listening on %s (vnc=%s cdp=%s display=%s workspace=%s managedChromium=%v)",
			cfg.ListenAddr, cfg.VNCAddr, cfg.CDPURL, cfg.Display, cfg.WorkspaceDir, chromiumMgr.Enabled())
		if err := server.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatalf("daemon server failed: %v", err)
		}
	}()

	<-stop
	cdp.Close()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	_ = chromiumMgr.Stop(shutdownCtx)
	_ = server.Shutdown(shutdownCtx)
}

func envOrDefault(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}
