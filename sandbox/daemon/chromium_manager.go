package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"
)

// ChromiumManager supervises the Chromium browser child process inside the sandbox container,
// allowing clean shutdown before Restic profile backups and clean startup after restore.
type ChromiumManager struct {
	enabled      bool
	binary       string
	display      string
	cdpPort      string
	cdpURL       string
	profileDir   string
	screenWidth  string
	screenHeight string

	mu      sync.Mutex
	running bool
	cmd     *exec.Cmd
	stopCh  chan struct{}
	exited  chan struct{}
}

type ChromiumManagerConfig struct {
	Enabled      bool
	Binary       string
	Display      string
	CDPPort      string
	CDPURL       string
	ProfileDir   string
	ScreenWidth  string
	ScreenHeight string
}

func NewChromiumManager(cfg ChromiumManagerConfig) *ChromiumManager {
	if cfg.Binary == "" {
		cfg.Binary = "chromium"
	}
	if cfg.Display == "" {
		cfg.Display = ":99"
	}
	if cfg.CDPPort == "" {
		cfg.CDPPort = "9222"
	}
	if cfg.CDPURL == "" {
		cfg.CDPURL = "http://127.0.0.1:" + cfg.CDPPort
	}
	if cfg.ProfileDir == "" {
		home, _ := os.UserHomeDir()
		if home == "" {
			home = "/home/user"
		}
		cfg.ProfileDir = filepath.Join(home, ".chrome-profile")
	}
	if cfg.ScreenWidth == "" {
		cfg.ScreenWidth = "1440"
	}
	if cfg.ScreenHeight == "" {
		cfg.ScreenHeight = "900"
	}
	return &ChromiumManager{
		enabled:      cfg.Enabled,
		binary:       cfg.Binary,
		display:      cfg.Display,
		cdpPort:      cfg.CDPPort,
		cdpURL:       strings.TrimRight(cfg.CDPURL, "/"),
		profileDir:   cfg.ProfileDir,
		screenWidth:  cfg.ScreenWidth,
		screenHeight: cfg.ScreenHeight,
	}
}

func (m *ChromiumManager) Enabled() bool {
	return m != nil && m.enabled
}

func (m *ChromiumManager) Start(ctx context.Context) error {
	if !m.Enabled() {
		return nil
	}
	m.mu.Lock()
	if m.running {
		m.mu.Unlock()
		return m.waitForCDP(ctx, 15*time.Second)
	}
	if err := os.MkdirAll(m.profileDir, 0o755); err != nil {
		m.mu.Unlock()
		return err
	}
	m.cleanupStaleProfileLocks()
	m.running = true
	stopCh := make(chan struct{})
	m.stopCh = stopCh
	m.mu.Unlock()

	if err := m.waitForX11Socket(ctx, 10*time.Second); err != nil {
		log.Printf("warning: X11 socket check timed out (%v); launching chromium anyway", err)
	}
	go m.superviseLoop(stopCh)
	return m.waitForCDP(ctx, 15*time.Second)
}

func (m *ChromiumManager) Stop(ctx context.Context) error {
	if !m.Enabled() {
		return nil
	}
	m.mu.Lock()
	if !m.running {
		m.cleanupStaleProfileLocks()
		m.mu.Unlock()
		return nil
	}
	m.running = false
	if m.stopCh != nil {
		close(m.stopCh)
		m.stopCh = nil
	}
	cmd := m.cmd
	exited := m.exited
	m.mu.Unlock()

	if cmd != nil && cmd.Process != nil {
		_ = cmd.Process.Signal(syscall.SIGTERM)
		waitCtx, cancel := context.WithTimeout(ctx, 5*time.Second)
		defer cancel()
		if exited != nil {
			select {
			case <-exited:
			case <-waitCtx.Done():
				_ = cmd.Process.Kill()
				select {
				case <-exited:
				case <-time.After(2 * time.Second):
				}
			}
		}
	}
	m.mu.Lock()
	m.cleanupStaleProfileLocks()
	m.mu.Unlock()
	return nil
}

func (m *ChromiumManager) superviseLoop(stopCh <-chan struct{}) {
	backoff := 1 * time.Second
	for {
		select {
		case <-stopCh:
			return
		default:
		}

		args := []string{
			"--no-sandbox",
			"--disable-dev-shm-usage",
			"--disable-gpu",
			"--no-first-run",
			"--no-default-browser-check",
			"--disable-background-networking",
			"--disable-sync",
			"--window-position=0,0",
			fmt.Sprintf("--window-size=%s,%s", m.screenWidth, m.screenHeight),
			"--start-maximized",
			"--remote-debugging-address=127.0.0.1",
			"--remote-debugging-port=" + m.cdpPort,
			"--user-data-dir=" + m.profileDir,
			"about:blank",
		}
		cmd := exec.Command(m.binary, args...)
		cmd.Env = append(os.Environ(), "DISPLAY="+m.display)
		logFile, err := os.OpenFile("/tmp/chromium.log", os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o644)
		if err == nil {
			cmd.Stdout = logFile
			cmd.Stderr = logFile
		}

		startedAt := time.Now()
		exited := make(chan struct{})
		if err := cmd.Start(); err != nil {
			if logFile != nil {
				_ = logFile.Close()
			}
			log.Printf("chromium start failed: %v", err)
			select {
			case <-stopCh:
				return
			case <-time.After(backoff):
				if backoff < 10*time.Second {
					backoff *= 2
				}
			}
			continue
		}

		m.mu.Lock()
		m.cmd = cmd
		m.exited = exited
		m.mu.Unlock()

		waitErr := cmd.Wait()
		close(exited)
		if logFile != nil {
			_ = logFile.Close()
		}

		m.mu.Lock()
		if m.cmd == cmd {
			m.cmd = nil
			m.exited = nil
		}
		stillRunning := m.running
		m.mu.Unlock()

		if !stillRunning {
			return
		}
		log.Printf("chromium exited unexpectedly (%v); restarting in %s", waitErr, backoff)
		if time.Since(startedAt) > 30*time.Second {
			backoff = 1 * time.Second
		}
		select {
		case <-stopCh:
			return
		case <-time.After(backoff):
			if backoff < 10*time.Second {
				backoff *= 2
			}
		}
	}
}

func (m *ChromiumManager) cleanupStaleProfileLocks() {
	for _, name := range []string{"SingletonLock", "SingletonCookie", "SingletonSocket"} {
		_ = os.Remove(filepath.Join(m.profileDir, name))
	}
}

func (m *ChromiumManager) waitForX11Socket(ctx context.Context, timeout time.Duration) error {
	dispNum := strings.TrimPrefix(strings.TrimSpace(m.display), ":")
	if dot := strings.IndexByte(dispNum, '.'); dot >= 0 {
		dispNum = dispNum[:dot]
	}
	if dispNum == "" {
		return nil
	}
	socketPath := filepath.Join("/tmp/.X11-unix", "X"+dispNum)
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		if _, err := os.Stat(socketPath); err == nil {
			return nil
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(150 * time.Millisecond):
		}
	}
	return errors.New("X11 socket " + socketPath + " not ready")
}

func (m *ChromiumManager) waitForCDP(ctx context.Context, timeout time.Duration) error {
	client := &http.Client{Timeout: 1 * time.Second}
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		req, _ := http.NewRequestWithContext(ctx, http.MethodGet, m.cdpURL+"/json/version", nil)
		resp, err := client.Do(req)
		if err == nil {
			_ = resp.Body.Close()
			if resp.StatusCode == http.StatusOK {
				return nil
			}
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(200 * time.Millisecond):
		}
	}
	return errors.New("chromium CDP did not become ready in time")
}
