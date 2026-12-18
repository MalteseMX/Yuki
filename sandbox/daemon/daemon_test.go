package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

func dialTestWS(t *testing.T, rawURL string, headers http.Header) (net.Conn, *bufio.Reader) {
	t.Helper()
	addr := strings.TrimPrefix(rawURL, "http://")
	slash := strings.IndexByte(addr, '/')
	host := addr[:slash]
	path := addr[slash:]

	conn, err := net.DialTimeout("tcp", host, 3*time.Second)
	if err != nil {
		t.Fatalf("dial %s: %v", host, err)
	}
	var keyBytes [16]byte
	_, _ = rand.Read(keyBytes[:])
	wsKey := base64.StdEncoding.EncodeToString(keyBytes[:])

	var req strings.Builder
	req.WriteString("GET " + path + " HTTP/1.1\r\n")
	req.WriteString("Host: " + host + "\r\n")
	req.WriteString("Upgrade: websocket\r\n")
	req.WriteString("Connection: Upgrade\r\n")
	req.WriteString("Sec-WebSocket-Version: 13\r\n")
	req.WriteString("Sec-WebSocket-Key: " + wsKey + "\r\n")
	for k, vals := range headers {
		for _, v := range vals {
			req.WriteString(k + ": " + v + "\r\n")
		}
	}
	req.WriteString("\r\n")
	if _, err := conn.Write([]byte(req.String())); err != nil {
		t.Fatalf("write handshake: %v", err)
	}
	br := bufio.NewReader(conn)
	statusLine, err := br.ReadString('\n')
	if err != nil {
		t.Fatalf("read status line: %v", err)
	}
	if !strings.Contains(statusLine, "101") {
		t.Fatalf("expected 101 Switching Protocols, got: %q", statusLine)
	}
	for {
		line, err := br.ReadString('\n')
		if err != nil {
			t.Fatalf("read header: %v", err)
		}
		if line == "\r\n" {
			break
		}
	}
	return conn, br
}

func writeClientMaskedFrame(t *testing.T, conn net.Conn, op byte, payload []byte) {
	t.Helper()
	var hdr [14]byte
	hdr[0] = 0x80 | op
	n := len(payload)
	offset := 2
	switch {
	case n <= 125:
		hdr[1] = 0x80 | byte(n)
	case n <= 65535:
		hdr[1] = 0x80 | 126
		binary.BigEndian.PutUint16(hdr[2:4], uint16(n))
		offset = 4
	default:
		t.Fatalf("payload too big for test helper")
	}
	mask := [4]byte{0x12, 0x34, 0x56, 0x78}
	copy(hdr[offset:offset+4], mask[:])
	offset += 4
	if _, err := conn.Write(hdr[:offset]); err != nil {
		t.Fatalf("write frame header: %v", err)
	}
	masked := make([]byte, n)
	for i := range payload {
		masked[i] = payload[i] ^ mask[i%4]
	}
	if _, err := conn.Write(masked); err != nil {
		t.Fatalf("write frame body: %v", err)
	}
}

func readServerFrame(t *testing.T, br *bufio.Reader) (byte, []byte) {
	t.Helper()
	var hdr [2]byte
	if _, err := io.ReadFull(br, hdr[:]); err != nil {
		t.Fatalf("read server frame hdr: %v", err)
	}
	op := hdr[0] & 0x0F
	length := int(hdr[1] & 0x7F)
	if length == 126 {
		var ext [2]byte
		if _, err := io.ReadFull(br, ext[:]); err != nil {
			t.Fatalf("read ext len: %v", err)
		}
		length = int(binary.BigEndian.Uint16(ext[:]))
	}
	body := make([]byte, length)
	if _, err := io.ReadFull(br, body); err != nil {
		t.Fatalf("read server frame body: %v", err)
	}
	return op, body
}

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
		VncAddr:           vncLn.Addr().String(),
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

	hdrs := http.Header{sandboxTokenHeader: []string{"secret-tok-123"}}
	rfbConn, rfbBr := dialTestWS(t, srv.URL+"/ws/rfb", hdrs)
	defer rfbConn.Close()

	op, banner := readServerFrame(t, rfbBr)
	if op != opBinary || string(banner) != "RFB 003.008\n" {
		t.Fatalf("unexpected RFB banner: op=%d data=%q", op, string(banner))
	}
	writeClientMaskedFrame(t, rfbConn, opBinary, []byte("RFB 003.008\n"))
	op, echoed := readServerFrame(t, rfbBr)
	if op != opBinary || string(echoed) != "RFB 003.008\n" {
		t.Fatalf("unexpected RFB echo: op=%d data=%q", op, string(echoed))
	}

	ctrlConn, ctrlBr := dialTestWS(t, srv.URL+"/ws/control", hdrs)
	defer ctrlConn.Close()

	writeClientMaskedFrame(t, ctrlConn, opText, []byte(`{"type":"ping"}`))
	writeClientMaskedFrame(t, ctrlConn, opText, []byte(`{"type":"inject_text","text":"你好，浏览器"}`))

	gotPong := false
	gotClip := false
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) && (!gotPong || !gotClip) {
		_ = ctrlConn.SetReadDeadline(time.Now().Add(500 * time.Millisecond))
		op, body := readServerFrame(t, ctrlBr)
		if op != opText {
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

func TestDaemonBrowserCdpAndShellEndpoints(t *testing.T) {
	var mu sync.Mutex
	currentURL := "https://example.com"
	var methodsSeen []string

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
			ws, err := upgradeWebSocket(w, r)
			if err != nil {
				return
			}
			defer ws.Close()
			op, raw, err := ws.ReadMessage()
			if err != nil || op != opText {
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
				if strings.Contains(expr, "data-yuki-ref") && strings.Contains(expr, "textSummary") {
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
			_ = ws.WriteFrame(opText, respBytes)
		default:
			http.NotFound(w, r)
		}
	}))
	defer mockCdp.Close()

	workDir := t.TempDir()
	daemonSrv := httptest.NewServer(newDaemonMux(DaemonConfig{
		CdpURL:       mockCdp.URL,
		WorkspaceDir: workDir,
		TrafficToken: "tok-browser",
	}))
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

	// 1. Navigate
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
