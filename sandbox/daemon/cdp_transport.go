package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

type BrowserDialogInfo struct {
	Type          string `json:"type"`
	Message       string `json:"message"`
	DefaultPrompt string `json:"defaultPrompt,omitempty"`
	Handled       string `json:"handled,omitempty"`
}

type BrowserDownloadInfo struct {
	Filename string `json:"filename"`
	Path     string `json:"path"`
	State    string `json:"state"`
}

type cdpSession struct {
	mu                 sync.Mutex
	conn               *websocket.Conn
	pageEnabled        bool
	runtimeEnabled     bool
	downloadConfigured bool
	lastDialog         *BrowserDialogInfo
	consoleErrors      []string
	downloadsByGUID    map[string]*BrowserDownloadInfo
	recentDownloads    []BrowserDownloadInfo
}

func (s *cdpSession) closeLocked() {
	if s.conn != nil {
		_ = s.conn.Close()
		s.conn = nil
	}
	s.pageEnabled = false
	s.runtimeEnabled = false
	s.downloadConfigured = false
}

func (s *cdpSession) recordConsoleErrorLocked(msg string) {
	trimmed := strings.TrimSpace(msg)
	if trimmed == "" {
		return
	}
	if len(trimmed) > 300 {
		trimmed = trimmed[:300]
	}
	s.consoleErrors = append(s.consoleErrors, trimmed)
	if len(s.consoleErrors) > 10 {
		s.consoleErrors = s.consoleErrors[len(s.consoleErrors)-10:]
	}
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
		sess = &cdpSession{
			downloadsByGUID: make(map[string]*BrowserDownloadInfo),
		}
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
	sess.runtimeEnabled = false
	sess.downloadConfigured = false
	return nil
}

func (c *CDPController) ensureDomainsEnabledLocked(ctx context.Context, wsURL string, sess *cdpSession) {
	if !sess.pageEnabled {
		if _, err := c.callCDPLocked(ctx, wsURL, sess, "Page.enable", map[string]any{}); err == nil {
			sess.pageEnabled = true
		}
	}
	if !sess.runtimeEnabled {
		if _, err := c.callCDPLocked(ctx, wsURL, sess, "Runtime.enable", map[string]any{}); err == nil {
			sess.runtimeEnabled = true
		}
	}
	if !sess.downloadConfigured && c.downloadsDir != "" {
		if _, err := c.callCDPLocked(ctx, wsURL, sess, "Browser.setDownloadBehavior", map[string]any{
			"behavior":      "allow",
			"downloadPath":  c.downloadsDir,
			"eventsEnabled": true,
		}); err == nil {
			sess.downloadConfigured = true
		}
	}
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
	c.ensureDomainsEnabledLocked(ctx, wsURL, sess)
	res, err := c.callCDPLocked(ctx, wsURL, sess, "Page.navigate", map[string]any{"url": targetURL})
	if err != nil {
		sess.closeLocked()
		return nil, err
	}
	c.waitLoadEventLocked(ctx, sess)
	return res, nil
}

func (c *CDPController) runNavCommandAndWaitLoad(ctx context.Context, wsURL string, method string, params map[string]any) (json.RawMessage, error) {
	sess := c.sessionFor(wsURL)
	sess.mu.Lock()
	defer sess.mu.Unlock()

	if err := c.ensureSessionConnLocked(ctx, wsURL, sess); err != nil {
		return nil, fmt.Errorf("cdp dial %s: %w", method, err)
	}
	c.ensureDomainsEnabledLocked(ctx, wsURL, sess)
	res, err := c.callCDPLocked(ctx, wsURL, sess, method, params)
	if err != nil {
		sess.closeLocked()
		return nil, err
	}
	c.waitLoadEventLocked(ctx, sess)
	return res, nil
}

func (c *CDPController) waitLoadEventLocked(ctx context.Context, sess *cdpSession) {
	if sess.conn == nil {
		return
	}
	waitDur := c.navWaitTimeout
	if waitDur <= 0 {
		waitDur = 4 * time.Second
	}
	waitDeadline := time.Now().Add(waitDur)
	if dl, ok := ctx.Deadline(); ok && dl.Before(waitDeadline) {
		waitDeadline = dl
	}
	_ = sess.conn.SetReadDeadline(waitDeadline)
	defer func() {
		if sess.conn != nil {
			_ = sess.conn.SetReadDeadline(time.Time{})
		}
	}()
	for {
		msgType, payload, readErr := sess.conn.ReadMessage()
		if readErr != nil {
			var netErr interface{ Timeout() bool }
			if errors.As(readErr, &netErr) && netErr.Timeout() {
				return
			}
			sess.closeLocked()
			return
		}
		if msgType != websocket.TextMessage {
			continue
		}
		method := c.handleCDPEventLocked(sess, payload)
		if method == "Page.loadEventFired" || method == "Page.frameStoppedLoading" {
			return
		}
	}
}

func (c *CDPController) handleCDPEventLocked(sess *cdpSession, payload []byte) string {
	var evt struct {
		Method string          `json:"method"`
		Params json.RawMessage `json:"params"`
	}
	if err := json.Unmarshal(payload, &evt); err != nil || evt.Method == "" {
		return ""
	}
	switch evt.Method {
	case "Page.javascriptDialogOpening":
		var p struct {
			Type          string `json:"type"`
			Message       string `json:"message"`
			DefaultPrompt string `json:"defaultPrompt"`
		}
		if json.Unmarshal(evt.Params, &p) == nil {
			accept := strings.EqualFold(p.Type, "alert")
			handled := "auto_dismissed"
			if accept {
				handled = "auto_accepted"
			}
			sess.lastDialog = &BrowserDialogInfo{
				Type:          p.Type,
				Message:       p.Message,
				DefaultPrompt: p.DefaultPrompt,
				Handled:       handled,
			}
			// Auto-dismiss/accept immediately so synchronous CDP calls never deadlock on alert/confirm/prompt.
			if sess.conn != nil {
				id := c.seq.Add(1)
				dismissBody, _ := json.Marshal(map[string]any{
					"id":     id,
					"method": "Page.handleJavaScriptDialog",
					"params": map[string]any{"accept": accept},
				})
				_ = sess.conn.SetWriteDeadline(time.Now().Add(3 * time.Second))
				_ = sess.conn.WriteMessage(websocket.TextMessage, dismissBody)
			}
		}
	case "Runtime.consoleAPICalled":
		var p struct {
			Type string `json:"type"`
			Args []struct {
				Value       any    `json:"value"`
				Description string `json:"description"`
			} `json:"args"`
		}
		if json.Unmarshal(evt.Params, &p) == nil && p.Type == "error" {
			var parts []string
			for _, a := range p.Args {
				if a.Description != "" {
					parts = append(parts, a.Description)
				} else if a.Value != nil {
					parts = append(parts, fmt.Sprint(a.Value))
				}
			}
			sess.recordConsoleErrorLocked(strings.Join(parts, " "))
		}
	case "Runtime.exceptionThrown":
		var p struct {
			ExceptionDetails struct {
				Text      string `json:"text"`
				Exception *struct {
					Description string `json:"description"`
				} `json:"exception"`
			} `json:"exceptionDetails"`
		}
		if json.Unmarshal(evt.Params, &p) == nil {
			msg := p.ExceptionDetails.Text
			if p.ExceptionDetails.Exception != nil && p.ExceptionDetails.Exception.Description != "" {
				msg = p.ExceptionDetails.Exception.Description
			}
			sess.recordConsoleErrorLocked(msg)
		}
	case "Browser.downloadWillBegin":
		var p struct {
			GUID              string `json:"guid"`
			SuggestedFilename string `json:"suggestedFilename"`
		}
		if json.Unmarshal(evt.Params, &p) == nil && p.GUID != "" {
			name := filepath.Base(strings.TrimSpace(p.SuggestedFilename))
			if name == "" || name == "." {
				name = p.GUID
			}
			sess.downloadsByGUID[p.GUID] = &BrowserDownloadInfo{
				Filename: name,
				Path:     "downloads/" + name,
				State:    "in_progress",
			}
		}
	case "Browser.downloadProgress":
		var p struct {
			GUID  string `json:"guid"`
			State string `json:"state"`
		}
		if json.Unmarshal(evt.Params, &p) == nil && p.GUID != "" {
			if info, ok := sess.downloadsByGUID[p.GUID]; ok {
				info.State = p.State
				if p.State == "completed" {
					sess.recentDownloads = append(sess.recentDownloads, *info)
					if len(sess.recentDownloads) > 20 {
						sess.recentDownloads = sess.recentDownloads[len(sess.recentDownloads)-20:]
					}
				}
			}
		}
	}
	return evt.Method
}

func (c *CDPController) sessionDiagnostics(wsURL string) (*BrowserDialogInfo, []string, []BrowserDownloadInfo) {
	sess := c.sessionFor(wsURL)
	sess.mu.Lock()
	defer sess.mu.Unlock()
	var dlg *BrowserDialogInfo
	if sess.lastDialog != nil {
		cp := *sess.lastDialog
		dlg = &cp
	}
	errs := make([]string, len(sess.consoleErrors))
	copy(errs, sess.consoleErrors)
	dls := make([]BrowserDownloadInfo, len(sess.recentDownloads))
	copy(dls, sess.recentDownloads)
	return dlg, errs, dls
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
			Method string          `json:"method"`
			Result json.RawMessage `json:"result"`
			Error  *struct {
				Code    int    `json:"code"`
				Message string `json:"message"`
			} `json:"error"`
		}
		if err := json.Unmarshal(payload, &resp); err != nil {
			continue
		}
		if resp.ID == 0 && resp.Method != "" {
			c.handleCDPEventLocked(sess, payload)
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
