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
	"strings"
	"syscall"
	"time"
)

const sandboxTokenHeader = "X-Yuki-Sandbox-Token"

// TextInjector injects UTF-8/CJK text into the active X11 window inside the cloud desktop.
type TextInjector func(ctx context.Context, text string) error

// ClipboardReader reads the current X11 clipboard text inside the cloud desktop.
type ClipboardReader func(ctx context.Context) (string, error)

type DaemonConfig struct {
	ListenAddr        string
	VncAddr           string
	TrafficToken      string
	Display           string
	ClipboardPollFreq time.Duration
	InjectText        TextInjector
	ReadClipboard     ClipboardReader
}

type controlMessage struct {
	Type string `json:"type"`
	Text string `json:"text,omitempty"`
}

func newDaemonMux(cfg DaemonConfig) http.Handler {
	if cfg.VncAddr == "" {
		cfg.VncAddr = "127.0.0.1:5900"
	}
	if cfg.ClipboardPollFreq <= 0 {
		cfg.ClipboardPollFreq = 800 * time.Millisecond
	}
	if cfg.InjectText == nil {
		cfg.InjectText = defaultX11TextInjector(cfg.Display)
	}
	if cfg.ReadClipboard == nil {
		cfg.ReadClipboard = defaultX11ClipboardReader(cfg.Display)
	}

	mux := http.NewServeMux()
	mux.HandleFunc("/healthz", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"status":"ok"}`))
	})
	mux.HandleFunc("/ws/rfb", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg.TrafficToken) {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		handleRFB(w, r, cfg.VncAddr)
	})
	mux.HandleFunc("/ws/control", func(w http.ResponseWriter, r *http.Request) {
		if !authorized(r, cfg.TrafficToken) {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		handleControl(w, r, cfg)
	})
	return mux
}

func authorized(r *http.Request, expected string) bool {
	if expected == "" {
		return true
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

	ws, err := upgradeWebSocket(w, r)
	if err != nil {
		return
	}
	defer ws.Close()

	done := make(chan struct{}, 2)

	// TCP (Xvnc :5900) -> WebSocket Binary Frames
	go func() {
		defer func() { done <- struct{}{} }()
		buf := make([]byte, 32*1024)
		for {
			n, err := tcpConn.Read(buf)
			if n > 0 {
				if werr := ws.WriteFrame(opBinary, buf[:n]); werr != nil {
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
			op, payload, err := ws.ReadMessage()
			if err != nil {
				return
			}
			if op == opBinary || op == opText {
				if _, werr := tcpConn.Write(payload); werr != nil {
					return
				}
			}
		}
	}()

	<-done
}

func handleControl(w http.ResponseWriter, r *http.Request, cfg DaemonConfig) {
	ws, err := upgradeWebSocket(w, r)
	if err != nil {
		return
	}
	defer ws.Close()

	ctx, cancel := context.WithCancel(r.Context())
	defer cancel()

	// Poll X11 clipboard and notify client on changes.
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
				lastText = text
				encoded, err := json.Marshal(controlMessage{Type: "clipboard_changed", Text: text})
				if err != nil {
					continue
				}
				if err := ws.WriteFrame(opText, encoded); err != nil {
					cancel()
					return
				}
			}
		}
	}()

	for {
		op, payload, err := ws.ReadMessage()
		if err != nil {
			if !errors.Is(err, io.EOF) {
				log.Printf("control ws closed: %v", err)
			}
			return
		}
		if op != opText {
			continue
		}
		var msg controlMessage
		if err := json.Unmarshal(payload, &msg); err != nil {
			continue
		}
		switch msg.Type {
		case "ping":
			_ = ws.WriteFrame(opText, []byte(`{"type":"pong"}`))
		case "inject_text":
			if msg.Text != "" {
				if err := cfg.InjectText(ctx, msg.Text); err != nil {
					log.Printf("inject_text failed: %v", err)
				}
			}
		}
	}
}

func defaultX11TextInjector(display string) TextInjector {
	if display == "" {
		display = ":99"
	}
	return func(ctx context.Context, text string) error {
		// Copy UTF-8/Chinese text to X11 clipboard via xclip, then trigger Ctrl+V via xdotool.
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
	display := flag.String("display", envOrDefault("DISPLAY", ":99"), "X11 display")
	flag.Parse()

	cfg := DaemonConfig{
		ListenAddr:   *listenAddr,
		VncAddr:      *vncAddr,
		TrafficToken: os.Getenv("YUKI_TRAFFIC_TOKEN"),
		Display:      *display,
	}

	server := &http.Server{
		Addr:              cfg.ListenAddr,
		Handler:           newDaemonMux(cfg),
		ReadHeaderTimeout: 10 * time.Second,
	}

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGINT, syscall.SIGTERM)

	go func() {
		log.Printf("yuki sandbox daemon listening on %s (vnc=%s display=%s)", cfg.ListenAddr, cfg.VncAddr, cfg.Display)
		if err := server.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatalf("daemon server failed: %v", err)
		}
	}()

	<-stop
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = server.Shutdown(ctx)
}

func envOrDefault(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}
