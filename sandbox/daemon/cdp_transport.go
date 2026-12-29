package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

type cdpSession struct {
	mu          sync.Mutex
	conn        *websocket.Conn
	pageEnabled bool
}

func (s *cdpSession) closeLocked() {
	if s.conn != nil {
		_ = s.conn.Close()
		s.conn = nil
	}
	s.pageEnabled = false
}

func (c *CDPController) evalInTarget(ctx context.Context, wsURL string, expr string) (json.RawMessage, error) {
	resRaw, err := c.callCDP(ctx, wsURL, "Runtime.evaluate", map[string]any{
		"expression":    expr,
		"returnByValue": true,
		"awaitPromise":  true,
	})
	if err != nil {
		return nil, err
	}
	var envelope struct {
		Result struct {
			Type        string          `json:"type"`
			Value       json.RawMessage `json:"value"`
			Description string          `json:"description"`
		} `json:"result"`
		ExceptionDetails *struct {
			Text      string `json:"text"`
			Exception *struct {
				Description string `json:"description"`
			} `json:"exception"`
		} `json:"exceptionDetails"`
	}
	if err := json.Unmarshal(resRaw, &envelope); err != nil {
		return nil, err
	}
	if envelope.ExceptionDetails != nil {
		msg := envelope.ExceptionDetails.Text
		if envelope.ExceptionDetails.Exception != nil && envelope.ExceptionDetails.Exception.Description != "" {
			msg = envelope.ExceptionDetails.Exception.Description
		}
		return nil, errors.New(msg)
	}
	if len(envelope.Result.Value) == 0 {
		return json.RawMessage("null"), nil
	}
	return envelope.Result.Value, nil
}

func (c *CDPController) sessionFor(wsURL string) *cdpSession {
	c.mu.Lock()
	defer c.mu.Unlock()
	sess, ok := c.sessions[wsURL]
	if !ok {
		sess = &cdpSession{}
		c.sessions[wsURL] = sess
	}
	return sess
}

func (c *CDPController) ensureSessionConnLocked(ctx context.Context, wsURL string, sess *cdpSession) error {
	if sess.conn != nil {
		return nil
	}
	conn, resp, err := c.dialer.DialContext(ctx, wsURL, nil)
	if resp != nil && resp.Body != nil {
		_ = resp.Body.Close()
	}
	if err != nil {
		return err
	}
	conn.SetReadLimit(16 * 1024 * 1024)
	sess.conn = conn
	sess.pageEnabled = false
	return nil
}

func (c *CDPController) callCDP(ctx context.Context, wsURL string, method string, params map[string]any) (json.RawMessage, error) {
	sess := c.sessionFor(wsURL)
	sess.mu.Lock()
	defer sess.mu.Unlock()

	res, err := c.callCDPLocked(ctx, wsURL, sess, method, params)
	if err == nil {
		return res, nil
	}
	// Retry once on a freshly established WebSocket if the persistent connection dropped.
	sess.closeLocked()
	if ctx.Err() != nil {
		return nil, err
	}
	return c.callCDPLocked(ctx, wsURL, sess, method, params)
}

func (c *CDPController) navigateAndWaitLoad(ctx context.Context, wsURL string, targetURL string) (json.RawMessage, error) {
	sess := c.sessionFor(wsURL)
	sess.mu.Lock()
	defer sess.mu.Unlock()

	if err := c.ensureSessionConnLocked(ctx, wsURL, sess); err != nil {
		return nil, fmt.Errorf("cdp dial Page.navigate: %w", err)
	}
	if !sess.pageEnabled {
		if _, err := c.callCDPLocked(ctx, wsURL, sess, "Page.enable", map[string]any{}); err == nil {
			sess.pageEnabled = true
		}
	}
	res, err := c.callCDPLocked(ctx, wsURL, sess, "Page.navigate", map[string]any{"url": targetURL})
	if err != nil {
		sess.closeLocked()
		return nil, err
	}

	waitDur := c.navWaitTimeout
	if waitDur <= 0 {
		waitDur = 1500 * time.Millisecond
	}
	waitDeadline := time.Now().Add(waitDur)
	if dl, ok := ctx.Deadline(); ok && dl.Before(waitDeadline) {
		waitDeadline = dl
	}
	_ = sess.conn.SetReadDeadline(waitDeadline)
	for {
		msgType, payload, readErr := sess.conn.ReadMessage()
		if readErr != nil {
			// Timeout waiting for loadEventFired is non-fatal (e.g. SPA hash navigation or mock server).
			var netErr interface{ Timeout() bool }
			if errors.As(readErr, &netErr) && netErr.Timeout() {
				_ = sess.conn.SetReadDeadline(time.Time{})
				return res, nil
			}
			sess.closeLocked()
			return res, nil
		}
		if msgType != websocket.TextMessage {
			continue
		}
		var evt struct {
			Method string `json:"method"`
		}
		if json.Unmarshal(payload, &evt) == nil &&
			(evt.Method == "Page.loadEventFired" || evt.Method == "Page.frameStoppedLoading") {
			_ = sess.conn.SetReadDeadline(time.Time{})
			return res, nil
		}
	}
}

func (c *CDPController) callCDPLocked(
	ctx context.Context,
	wsURL string,
	sess *cdpSession,
	method string,
	params map[string]any,
) (json.RawMessage, error) {
	if err := c.ensureSessionConnLocked(ctx, wsURL, sess); err != nil {
		return nil, fmt.Errorf("cdp dial %s: %w", method, err)
	}

	deadline := time.Now().Add(20 * time.Second)
	if dl, ok := ctx.Deadline(); ok && dl.Before(deadline) {
		deadline = dl
	}

	id := c.seq.Add(1)
	reqBody, err := json.Marshal(map[string]any{
		"id":     id,
		"method": method,
		"params": params,
	})
	if err != nil {
		return nil, err
	}

	_ = sess.conn.SetWriteDeadline(deadline)
	if err := sess.conn.WriteMessage(websocket.TextMessage, reqBody); err != nil {
		return nil, fmt.Errorf("cdp write %s: %w", method, err)
	}

	_ = sess.conn.SetReadDeadline(deadline)
	defer func() {
		if sess.conn != nil {
			_ = sess.conn.SetReadDeadline(time.Time{})
		}
	}()

	for {
		msgType, payload, err := sess.conn.ReadMessage()
		if err != nil {
			return nil, fmt.Errorf("cdp read %s: %w", method, err)
		}
		if msgType != websocket.TextMessage {
			continue
		}
		var resp struct {
			ID     int64           `json:"id"`
			Result json.RawMessage `json:"result"`
			Error  *struct {
				Code    int    `json:"code"`
				Message string `json:"message"`
			} `json:"error"`
		}
		if err := json.Unmarshal(payload, &resp); err != nil {
			continue
		}
		if resp.ID != id {
			continue
		}
		if resp.Error != nil {
			return nil, fmt.Errorf("cdp %s error %d: %s", method, resp.Error.Code, resp.Error.Message)
		}
		return resp.Result, nil
	}
}
