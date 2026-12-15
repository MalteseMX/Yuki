package main

import (
	"bufio"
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
	// Mock Xvnc TCP server sending RFB banner then echoing client bytes.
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

	// 1. Healthz
	resp, err := http.Get(srv.URL + "/healthz")
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("healthz failed: %v", err)
	}
	_ = resp.Body.Close()

	// 2. Reject missing token
	unauth, err := http.Get(srv.URL + "/ws/rfb")
	if err != nil || unauth.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 for missing token, got %v %v", unauth, err)
	}
	_ = unauth.Body.Close()

	// 3. RFB binary bridge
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

	// 4. Control channel: ping -> pong, inject_text, clipboard_changed
	ctrlConn, ctrlBr := dialTestWS(t, srv.URL+"/ws/control", hdrs)
	defer ctrlConn.Close()

	writeClientMaskedFrame(t, ctrlConn, opText, []byte(`{"type":"ping"}`))
	writeClientMaskedFrame(t, ctrlConn, opText, []byte(`{"type":"inject_text","text":"你好，云桌面"}`))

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
	if !gotPong {
		t.Fatalf("did not receive pong on /ws/control")
	}
	if !gotClip {
		t.Fatalf("did not receive clipboard_changed on /ws/control")
	}
	mu.Lock()
	defer mu.Unlock()
	if len(injected) != 1 || injected[0] != "你好，云桌面" {
		t.Fatalf("unexpected injected text: %v", injected)
	}
}
