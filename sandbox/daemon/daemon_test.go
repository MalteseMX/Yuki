package main

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/gorilla/websocket"
)

func TestDaemonHealthAuthRfbAndControl(t *testing.T) {
	vncLn, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen mock vnc: %v", err)
	}
	defer vncLn.Close()
	go func() {
		for {
			c, err := vncLn.Accept()
			if err != nil {
				return
			}
			go func(conn net.Conn) {
				defer conn.Close()
				_, _ = conn.Write([]byte("RFB 003.008\n"))
				_, _ = io.Copy(conn, conn)
			}(c)
		}
	}()

	var mu sync.Mutex
	var injected []string
	clipValue := "复制的中文内容"

	srv := httptest.NewServer(newDaemonMux(DaemonConfig{
		VNCAddr:           vncLn.Addr().String(),
		WorkspaceDir:      t.TempDir(),
		TrafficToken:      "secret-tok-123",
		ClipboardPollFreq: 30 * time.Millisecond,
		InjectText: func(_ context.Context, text string) error {
			mu.Lock()
			injected = append(injected, text)
			mu.Unlock()
			return nil
		},
		ReadClipboard: func(_ context.Context) (string, error) {
			return clipValue, nil
		},
	}))
	defer srv.Close()

	resp, err := http.Get(srv.URL + "/healthz")
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("healthz failed: %v", err)
	}
	_ = resp.Body.Close()

	unauth, err := http.Get(srv.URL + "/ws/rfb")
	if err != nil || unauth.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 for missing token, got %v %v", unauth, err)
	}
	_ = unauth.Body.Close()

	// Verify live reload of traffic token from TrafficTokenFile (used by E2B Firecracker snapshots).
	tokenDir := t.TempDir()
	tokenFile := filepath.Join(tokenDir, ".yuki-traffic-token")
	liveSrv := httptest.NewServer(newDaemonMux(DaemonConfig{
		WorkspaceDir:     tokenDir,
		TrafficTokenFile: tokenFile,
	}))
	defer liveSrv.Close()

	// Before token file exists, daemon stays fail-closed (401) even with a token header.
	reqBefore, _ := http.NewRequest(http.MethodGet, liveSrv.URL+"/api/files?path=a.txt", nil)
	reqBefore.Header.Set(sandboxTokenHeader, "dynamic-tok-xyz")
	respBefore, err := http.DefaultClient.Do(reqBefore)
	if err != nil || respBefore.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 before token file created, got %v %v", respBefore, err)
	}
	_ = respBefore.Body.Close()

	if err := os.WriteFile(tokenFile, []byte("dynamic-tok-xyz\n"), 0o600); err != nil {
		t.Fatalf("write token file: %v", err)
	}
	reqAfter, _ := http.NewRequest(http.MethodGet, liveSrv.URL+"/api/files?path=a.txt", nil)
	reqAfter.Header.Set(sandboxTokenHeader, "dynamic-tok-xyz")
	respAfter, err := http.DefaultClient.Do(reqAfter)
	if err != nil || respAfter.StatusCode != http.StatusNotFound {
		t.Fatalf("expected authorized request (404 missing file) after token file written, got %v %v", respAfter, err)
	}
	_ = respAfter.Body.Close()

	wsBase := "ws" + strings.TrimPrefix(srv.URL, "http")
	hdrs := http.Header{sandboxTokenHeader: []string{"secret-tok-123"}}
	rfbConn, _, err := websocket.DefaultDialer.Dial(wsBase+"/ws/rfb", hdrs)
	if err != nil {
		t.Fatalf("dial /ws/rfb: %v", err)
	}
	defer rfbConn.Close()

	msgType, banner, err := rfbConn.ReadMessage()
	if err != nil || msgType != websocket.BinaryMessage || string(banner) != "RFB 003.008\n" {
		t.Fatalf("unexpected RFB banner: type=%d data=%q err=%v", msgType, string(banner), err)
	}
	if err := rfbConn.WriteMessage(websocket.BinaryMessage, []byte("RFB 003.008\n")); err != nil {
		t.Fatalf("write RFB echo: %v", err)
	}
	msgType, echoed, err := rfbConn.ReadMessage()
	if err != nil || msgType != websocket.BinaryMessage || string(echoed) != "RFB 003.008\n" {
		t.Fatalf("unexpected RFB echo: type=%d data=%q err=%v", msgType, string(echoed), err)
	}

	ctrlConn, _, err := websocket.DefaultDialer.Dial(wsBase+"/ws/control", hdrs)
	if err != nil {
		t.Fatalf("dial /ws/control: %v", err)
	}
	defer ctrlConn.Close()

	if err := ctrlConn.WriteMessage(websocket.TextMessage, []byte(`{"type":"ping"}`)); err != nil {
		t.Fatalf("write ping: %v", err)
	}
	if err := ctrlConn.WriteMessage(websocket.TextMessage, []byte(`{"type":"inject_text","text":"你好，浏览器"}`)); err != nil {
		t.Fatalf("write inject_text: %v", err)
	}

	gotPong := false
	gotClip := false
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) && (!gotPong || !gotClip) {
		_ = ctrlConn.SetReadDeadline(time.Now().Add(500 * time.Millisecond))
		mt, body, readErr := ctrlConn.ReadMessage()
		if readErr != nil || mt != websocket.TextMessage {
			continue
		}
		var msg controlMessage
		if err := json.Unmarshal(body, &msg); err != nil {
			continue
		}
		if msg.Type == "pong" {
			gotPong = true
		}
		if msg.Type == "clipboard_changed" && msg.Text == "复制的中文内容" {
			gotClip = true
		}
	}
	if !gotPong || !gotClip {
		t.Fatalf("control channel failed: pong=%v clip=%v", gotPong, gotClip)
	}
	mu.Lock()
	defer mu.Unlock()
	if len(injected) != 1 || injected[0] != "你好，浏览器" {
		t.Fatalf("unexpected injected text: %v", injected)
	}
}

func TestDaemonFailsClosedWhenTokenEmpty(t *testing.T) {
	failClosedSrv := httptest.NewServer(newDaemonMux(DaemonConfig{
		WorkspaceDir: t.TempDir(),
	}))
	defer failClosedSrv.Close()

	shellResp, err := http.Post(
		failClosedSrv.URL+"/api/shell/exec",
		"application/json",
		strings.NewReader(`{"command":"echo pwned"}`),
	)
	if err != nil {
		t.Fatalf("POST /api/shell/exec: %v", err)
	}
	_ = shellResp.Body.Close()
	if shellResp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 when TrafficToken is empty, got %d", shellResp.StatusCode)
	}
}

func TestDaemonBlocksSymlinkEscape(t *testing.T) {
	outsideDir := t.TempDir()
	secretFile := filepath.Join(outsideDir, "secret.txt")
	if err := os.WriteFile(secretFile, []byte("top-secret"), 0o600); err != nil {
		t.Fatalf("write secret: %v", err)
	}
	workDir := t.TempDir()
	linkPath := filepath.Join(workDir, "escape-link")
	if err := os.Symlink(outsideDir, linkPath); err != nil {
		t.Skipf("symlinks unavailable on this OS/privilege level: %v", err)
	}

	srv := httptest.NewServer(newDaemonMux(DaemonConfig{
		WorkspaceDir: workDir,
		TrafficToken: "tok-sec",
	}))
	defer srv.Close()

	readReq, _ := http.NewRequest(http.MethodGet, srv.URL+"/api/files?path=escape-link/secret.txt", nil)
	readReq.Header.Set(sandboxTokenHeader, "tok-sec")
	readResp, err := http.DefaultClient.Do(readReq)
	if err != nil {
		t.Fatalf("GET symlink file: %v", err)
	}
	_ = readResp.Body.Close()
	if readResp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected 400 rejecting symlink read escape, got %d", readResp.StatusCode)
	}

	writeReq, _ := http.NewRequest(http.MethodPost, srv.URL+"/api/files?path=escape-link/pwn.txt", strings.NewReader("bad"))
	writeReq.Header.Set(sandboxTokenHeader, "tok-sec")
	writeResp, err := http.DefaultClient.Do(writeReq)
	if err != nil {
		t.Fatalf("POST symlink file: %v", err)
	}
	_ = writeResp.Body.Close()
	if writeResp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected 400 rejecting symlink write escape, got %d", writeResp.StatusCode)
	}
}

func TestDaemonBrowserCdpReusesPersistentConnectionAndShellEndpoints(t *testing.T) {
	var mu sync.Mutex
	currentURL := "https://example.com"
	var methodsSeen []string
	var cdpDialCount atomic.Int32

	var mockCdp *httptest.Server
	mockCdp = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/json/version":
			writeJSON(w, http.StatusOK, map[string]any{"Browser": "Chromium/125"})
		case "/json/list":
			wsURL := "ws://" + strings.TrimPrefix(mockCdp.URL, "http://") + "/devtools/page/tab-1"
			mu.Lock()
			u := currentURL
			mu.Unlock()
			writeJSON(w, http.StatusOK, []map[string]any{
				{"id": "tab-1", "type": "page", "title": "Example", "url": u, "webSocketDebuggerUrl": wsURL},
			})
		case "/devtools/page/tab-1":
			ws, err := wsUpgrader.Upgrade(w, r, nil)
			if err != nil {
				return
			}
			defer ws.Close()
			cdpDialCount.Add(1)

			// Keep serving multiple CDP commands on the SAME persistent WebSocket connection.
			for {
				msgType, raw, err := ws.ReadMessage()
				if err != nil || msgType != websocket.TextMessage {
					return
				}
				var cmd struct {
					ID     int64          `json:"id"`
					Method string         `json:"method"`
					Params map[string]any `json:"params"`
				}
				_ = json.Unmarshal(raw, &cmd)
				mu.Lock()
				methodsSeen = append(methodsSeen, cmd.Method)
				if cmd.Method == "Page.navigate" {
					if u, ok := cmd.Params["url"].(string); ok {
						currentURL = u
					}
				}
				mu.Unlock()

				var result any = map[string]any{}
				switch cmd.Method {
				case "Page.captureScreenshot":
					result = map[string]any{"data": base64.StdEncoding.EncodeToString([]byte("PNGDATA"))}
				case "Runtime.evaluate":
					expr, _ := cmd.Params["expression"].(string)
					if strings.Contains(expr, "__yukiRefMap") && strings.Contains(expr, "textSummary") {
						result = map[string]any{
							"result": map[string]any{
								"type": "object",
								"value": map[string]any{
									"url":         "https://news.ycombinator.com",
									"title":       "HN",
									"textSummary": "Top stories",
									"elements": []map[string]any{
										{"ref": "e1", "role": "link", "tag": "a", "name": "Login", "x": 100, "y": 20, "width": 50, "height": 20},
									},
								},
							},
						}
					} else if strings.Contains(expr, "getBoundingClientRect") {
						result = map[string]any{"result": map[string]any{"type": "object", "value": map[string]any{"x": 100, "y": 20}}}
					} else {
						result = map[string]any{"result": map[string]any{"type": "object", "value": map[string]any{"url": currentURL, "title": "HN"}}}
					}
				}
				respBytes, _ := json.Marshal(map[string]any{"id": cmd.ID, "result": result})
				if err := ws.WriteMessage(websocket.TextMessage, respBytes); err != nil {
					return
				}
				if cmd.Method == "Page.navigate" {
					evtBytes, _ := json.Marshal(map[string]any{"method": "Page.loadEventFired", "params": map[string]any{}})
					if err := ws.WriteMessage(websocket.TextMessage, evtBytes); err != nil {
						return
					}
				}
			}
		default:
			http.NotFound(w, r)
		}
	}))
	defer mockCdp.Close()

	workDir := t.TempDir()
	handler, cdp := newDaemonHandler(DaemonConfig{
		CDPURL:       mockCdp.URL,
		WorkspaceDir: workDir,
		TrafficToken: "tok-browser",
	})
	defer cdp.Close()
	daemonSrv := httptest.NewServer(handler)
	defer daemonSrv.Close()

	postJSON := func(path string, body any) *http.Response {
		b, _ := json.Marshal(body)
		req, _ := http.NewRequest(http.MethodPost, daemonSrv.URL+path, bytes.NewReader(b))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set(sandboxTokenHeader, "tok-browser")
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatalf("POST %s failed: %v", path, err)
		}
		return resp
	}

	// 1. Navigate (must resolve immediately via Page.loadEventFired)
	navResp := postJSON("/api/browser/navigate", BrowserNavigateRequest{Action: "goto", URL: "https://news.ycombinator.com"})
	defer navResp.Body.Close()
	if navResp.StatusCode != http.StatusOK {
		t.Fatalf("navigate status=%d", navResp.StatusCode)
	}
	var navOut BrowserNavigateResponse
	_ = json.NewDecoder(navResp.Body).Decode(&navOut)
	if navOut.URL != "https://news.ycombinator.com" || len(navOut.Tabs) != 1 {
		t.Fatalf("unexpected navigate output: %+v", navOut)
	}

	// 2. Snapshot with CDP screenshot
	snapResp := postJSON("/api/browser/snapshot", BrowserSnapshotRequest{IncludeScreenshot: true})
	defer snapResp.Body.Close()
	if snapResp.StatusCode != http.StatusOK {
		t.Fatalf("snapshot status=%d", snapResp.StatusCode)
	}
	var snapOut BrowserSnapshotResponse
	_ = json.NewDecoder(snapResp.Body).Decode(&snapOut)
	if len(snapOut.Elements) != 1 || snapOut.Elements[0].Ref != "e1" || snapOut.ScreenshotBase64 == "" {
		t.Fatalf("unexpected snapshot output: %+v", snapOut)
	}

	// 3. Click by ref e1
	actResp := postJSON("/api/browser/act", BrowserActRequest{Action: "click", Ref: "e1"})
	defer actResp.Body.Close()
	if actResp.StatusCode != http.StatusOK {
		t.Fatalf("act status=%d", actResp.StatusCode)
	}

	// Assert persistent CDP WebSocket connection was dialed ONLY ONCE across navigate + snapshot + click.
	if got := cdpDialCount.Load(); got != 1 {
		t.Fatalf("expected 1 persistent CDP WebSocket dial across all actions, got %d", got)
	}

	// 4. Shell data-processing execution inside workspace
	shellResp := postJSON("/api/shell/exec", ShellExecRequest{Command: "echo hello-shell"})
	defer shellResp.Body.Close()
	if shellResp.StatusCode != http.StatusOK {
		t.Fatalf("shell status=%d", shellResp.StatusCode)
	}
	var shellOut ShellExecResponse
	_ = json.NewDecoder(shellResp.Body).Decode(&shellOut)
	if shellOut.ExitCode != 0 || !strings.Contains(shellOut.Stdout, "hello-shell") {
		t.Fatalf("unexpected shell output: %+v", shellOut)
	}

	// 5. Workspace file upload & download + path traversal rejection
	uploadReq, _ := http.NewRequest(http.MethodPost, daemonSrv.URL+"/api/files?path=data/out.csv", strings.NewReader("a,b\n1,2\n"))
	uploadReq.Header.Set(sandboxTokenHeader, "tok-browser")
	upResp, err := http.DefaultClient.Do(uploadReq)
	if err != nil || upResp.StatusCode != http.StatusOK {
		t.Fatalf("file upload failed: %v %v", err, upResp)
	}
	_ = upResp.Body.Close()

	dlReq, _ := http.NewRequest(http.MethodGet, daemonSrv.URL+"/api/files?path=data/out.csv", nil)
	dlReq.Header.Set(sandboxTokenHeader, "tok-browser")
	dlResp, err := http.DefaultClient.Do(dlReq)
	if err != nil || dlResp.StatusCode != http.StatusOK {
		t.Fatalf("file download failed: %v %v", err, dlResp)
	}
	dlBytes, _ := io.ReadAll(dlResp.Body)
	_ = dlResp.Body.Close()
	if string(dlBytes) != "a,b\n1,2\n" {
		t.Fatalf("unexpected downloaded bytes: %q", string(dlBytes))
	}

	badReq, _ := http.NewRequest(http.MethodGet, daemonSrv.URL+"/api/files?path=../../etc/passwd", nil)
	badReq.Header.Set(sandboxTokenHeader, "tok-browser")
	badResp, _ := http.DefaultClient.Do(badReq)
	if badResp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected 400 on path traversal, got %d", badResp.StatusCode)
	}
	_ = badResp.Body.Close()
}

func TestValidateNavURLAndDaemonBlocksUnsafeSchemesAndPrivateHosts(t *testing.T) {
	cases := []struct {
		url          string
		allowPrivate bool
		wantErr      bool
	}{
		{"https://example.com/path", false, false},
		{"about:blank", false, false},
		{"file:///etc/passwd", false, true},
		{"chrome://settings", false, true},
		{"javascript:alert(1)", false, true},
		{"http://127.0.0.1:9222/json/list", false, true},
		{"http://169.254.169.254/latest/meta-data/", false, true},
		{"http://10.0.0.1/admin", false, true},
		{"http://user:pass@example.com/", false, true},
		{"http://127.0.0.1:8080/local", true, false},
	}
	for _, tc := range cases {
		err := ValidateNavURL(tc.url, tc.allowPrivate)
		if tc.wantErr && err == nil {
			t.Errorf("ValidateNavURL(%q, %v) expected error, got nil", tc.url, tc.allowPrivate)
		}
		if !tc.wantErr && err != nil {
			t.Errorf("ValidateNavURL(%q, %v) unexpected error: %v", tc.url, tc.allowPrivate, err)
		}
	}

	srv := httptest.NewServer(newDaemonMux(DaemonConfig{
		WorkspaceDir: t.TempDir(),
		TrafficToken: "tok-nav",
	}))
	defer srv.Close()

	body, _ := json.Marshal(BrowserNavigateRequest{Action: "goto", URL: "file:///etc/passwd"})
	req, _ := http.NewRequest(http.MethodPost, srv.URL+"/api/browser/navigate", bytes.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set(sandboxTokenHeader, "tok-nav")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("navigate file:// failed: %v", err)
	}
	_ = resp.Body.Close()
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected 400 for file:// navigation, got %d", resp.StatusCode)
	}
}

func TestDaemonDialogAutoHandlingAndExtendedActions(t *testing.T) {
	var mu sync.Mutex
	var handledDialog bool
	var uploadedFiles []string
	var keyCombos []int

	var mockCdp *httptest.Server
	mockCdp = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/json/list":
			wsURL := "ws://" + strings.TrimPrefix(mockCdp.URL, "http://") + "/devtools/page/tab-1"
			writeJSON(w, http.StatusOK, []map[string]any{
				{"id": "tab-1", "type": "page", "title": "App", "url": "https://example.com", "webSocketDebuggerUrl": wsURL},
			})
		case "/devtools/page/tab-1":
			ws, err := wsUpgrader.Upgrade(w, r, nil)
			if err != nil {
				return
			}
			defer ws.Close()
			for {
				_, raw, err := ws.ReadMessage()
				if err != nil {
					return
				}
				var cmd struct {
					ID     int64          `json:"id"`
					Method string         `json:"method"`
					Params map[string]any `json:"params"`
				}
				_ = json.Unmarshal(raw, &cmd)

				switch cmd.Method {
				case "Page.handleJavaScriptDialog":
					mu.Lock()
					handledDialog = true
					mu.Unlock()
				case "DOM.setFileInputFiles":
					if fs, ok := cmd.Params["files"].([]any); ok {
						mu.Lock()
						for _, f := range fs {
							if s, ok := f.(string); ok {
								uploadedFiles = append(uploadedFiles, s)
							}
						}
						mu.Unlock()
					}
				case "Input.dispatchKeyEvent":
					if m, ok := cmd.Params["modifiers"].(float64); ok && cmd.Params["type"] == "keyDown" {
						mu.Lock()
						keyCombos = append(keyCombos, int(m))
						mu.Unlock()
					}
				}

				if cmd.Method == "Input.dispatchMouseEvent" && cmd.Params["type"] == "mouseReleased" {
					evt, _ := json.Marshal(map[string]any{
						"method": "Page.javascriptDialogOpening",
						"params": map[string]any{"type": "alert", "message": "Saved!"},
					})
					_ = ws.WriteMessage(websocket.TextMessage, evt)
				}

				var result any = map[string]any{}
				switch cmd.Method {
				case "Runtime.evaluate":
					if returnByValue, _ := cmd.Params["returnByValue"].(bool); !returnByValue {
						result = map[string]any{"result": map[string]any{"objectId": "obj-file-input"}}
					} else {
						result = map[string]any{"result": map[string]any{"type": "object", "value": map[string]any{"url": "https://example.com", "title": "App"}}}
					}
				case "DOM.requestNode":
					result = map[string]any{"nodeId": 77}
				}
				respBytes, _ := json.Marshal(map[string]any{"id": cmd.ID, "result": result})
				_ = ws.WriteMessage(websocket.TextMessage, respBytes)
			}
		default:
			http.NotFound(w, r)
		}
	}))
	defer mockCdp.Close()

	workDir := t.TempDir()
	samplePath := filepath.Join(workDir, "upload.txt")
	_ = os.WriteFile(samplePath, []byte("hello"), 0o644)

	handler, cdp := newDaemonHandler(DaemonConfig{
		CDPURL:       mockCdp.URL,
		WorkspaceDir: workDir,
		TrafficToken: "tok-act",
	})
	defer cdp.Close()
	srv := httptest.NewServer(handler)
	defer srv.Close()

	doAct := func(req BrowserActRequest) BrowserActResponse {
		b, _ := json.Marshal(req)
		httpReq, _ := http.NewRequest(http.MethodPost, srv.URL+"/api/browser/act", bytes.NewReader(b))
		httpReq.Header.Set("Content-Type", "application/json")
		httpReq.Header.Set(sandboxTokenHeader, "tok-act")
		resp, err := http.DefaultClient.Do(httpReq)
		if err != nil {
			t.Fatalf("act %s failed: %v", req.Action, err)
		}
		defer resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			raw, _ := io.ReadAll(resp.Body)
			t.Fatalf("act %s status=%d body=%s", req.Action, resp.StatusCode, string(raw))
		}
		var out BrowserActResponse
		_ = json.NewDecoder(resp.Body).Decode(&out)
		return out
	}

	x, y := 200.0, 300.0
	res := doAct(BrowserActRequest{Action: "click_at", X: &x, Y: &y})
	if res.LastDialog == nil || res.LastDialog.Message != "Saved!" {
		t.Fatalf("expected auto-handled dialog recorded, got %+v", res.LastDialog)
	}
	doAct(BrowserActRequest{Action: "press", Key: "Control+a"})
	doAct(BrowserActRequest{Action: "upload_file", Ref: "e1", FilePath: "upload.txt"})

	mu.Lock()
	defer mu.Unlock()
	if !handledDialog {
		t.Fatalf("expected Page.handleJavaScriptDialog to be auto-sent")
	}
	if len(keyCombos) == 0 || keyCombos[0] != 2 {
		t.Fatalf("expected Ctrl modifier=2, got %v", keyCombos)
	}
	if len(uploadedFiles) != 1 || !strings.HasSuffix(uploadedFiles[0], "upload.txt") {
		t.Fatalf("expected uploaded workspace file, got %v", uploadedFiles)
	}
}
