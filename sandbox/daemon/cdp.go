package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/gorilla/websocket"
)

type BrowserTab struct {
	TargetID string `json:"targetId"`
	Title    string `json:"title"`
	URL      string `json:"url"`
	Active   bool   `json:"active"`
}

type BrowserElement struct {
	Ref      string  `json:"ref"`
	Role     string  `json:"role"`
	Tag      string  `json:"tag"`
	Name     string  `json:"name"`
	Value    string  `json:"value,omitempty"`
	Href     string  `json:"href,omitempty"`
	Disabled bool    `json:"disabled,omitempty"`
	X        float64 `json:"x"`
	Y        float64 `json:"y"`
	Width    float64 `json:"width"`
	Height   float64 `json:"height"`
}

type BrowserNavigateRequest struct {
	Action   string `json:"action"`
	URL      string `json:"url,omitempty"`
	TargetID string `json:"targetId,omitempty"`
}

type BrowserNavigateResponse struct {
	OK       bool         `json:"ok"`
	TargetID string       `json:"targetId"`
	URL      string       `json:"url"`
	Title    string       `json:"title"`
	Tabs     []BrowserTab `json:"tabs"`
}

type BrowserSnapshotRequest struct {
	IncludeScreenshot bool `json:"includeScreenshot"`
	MaxElements       int  `json:"maxElements"`
	MaxTextChars      int  `json:"maxTextChars"`
}

type BrowserSnapshotResponse struct {
	TargetID         string           `json:"targetId"`
	URL              string           `json:"url"`
	Title            string           `json:"title"`
	Elements         []BrowserElement `json:"elements"`
	TextSummary      string           `json:"textSummary"`
	ScreenshotBase64 string           `json:"screenshotBase64,omitempty"`
}

type BrowserActRequest struct {
	Action   string `json:"action"`
	Ref      string `json:"ref,omitempty"`
	Selector string `json:"selector,omitempty"`
	Text     string `json:"text,omitempty"`
	Key      string `json:"key,omitempty"`
	Value    string `json:"value,omitempty"`
	DeltaY   int    `json:"deltaY,omitempty"`
	WaitMs   int    `json:"waitMs,omitempty"`
}

type BrowserActResponse struct {
	OK      bool   `json:"ok"`
	URL     string `json:"url"`
	Title   string `json:"title"`
	Message string `json:"message"`
}

type BrowserEvalRequest struct {
	Expression string `json:"expression"`
}

type BrowserEvalResponse struct {
	OK     bool            `json:"ok"`
	Result json.RawMessage `json:"result,omitempty"`
	Error  string          `json:"error,omitempty"`
}

type cdpTarget struct {
	ID                   string `json:"id"`
	Type                 string `json:"type"`
	Title                string `json:"title"`
	URL                  string `json:"url"`
	WebSocketDebuggerURL string `json:"webSocketDebuggerUrl"`
}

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

type CDPController struct {
	baseURL        string
	httpClient     *http.Client
	dialer         *websocket.Dialer
	mu             sync.Mutex
	activeTarget   string
	sessions       map[string]*cdpSession
	navWaitTimeout time.Duration
	seq            atomic.Int64
}

func NewCDPController(baseURL string) *CDPController {
	trimmed := strings.TrimRight(strings.TrimSpace(baseURL), "/")
	if trimmed == "" {
		trimmed = "http://127.0.0.1:9222"
	}
	return &CDPController{
		baseURL:        trimmed,
		httpClient:     &http.Client{Timeout: 15 * time.Second},
		dialer:         &websocket.Dialer{HandshakeTimeout: 10 * time.Second},
		sessions:       make(map[string]*cdpSession),
		navWaitTimeout: 1500 * time.Millisecond,
	}
}

func (c *CDPController) Close() {
	c.mu.Lock()
	sessions := c.sessions
	c.sessions = make(map[string]*cdpSession)
	c.mu.Unlock()

	for _, sess := range sessions {
		sess.mu.Lock()
		sess.closeLocked()
		sess.mu.Unlock()
	}
}

func (c *CDPController) IsReady(ctx context.Context) bool {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, c.baseURL+"/json/version", nil)
	if err != nil {
		return false
	}
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return false
	}
	_ = resp.Body.Close()
	return resp.StatusCode == http.StatusOK
}

func (c *CDPController) listPageTargets(ctx context.Context) ([]cdpTarget, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, c.baseURL+"/json/list", nil)
	if err != nil {
		return nil, err
	}
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return nil, fmt.Errorf("cdp /json/list unreachable: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		body, _ := io.ReadAll(resp.Body)
		return nil, fmt.Errorf("cdp /json/list HTTP %d: %s", resp.StatusCode, string(body))
	}
	var all []cdpTarget
	if err := json.NewDecoder(resp.Body).Decode(&all); err != nil {
		return nil, err
	}
	pages := make([]cdpTarget, 0, len(all))
	for _, t := range all {
		if t.Type == "page" && t.WebSocketDebuggerURL != "" {
			pages = append(pages, t)
		}
	}
	return pages, nil
}

func (c *CDPController) resolveActiveTarget(ctx context.Context) (cdpTarget, []cdpTarget, error) {
	pages, err := c.listPageTargets(ctx)
	if err != nil {
		return cdpTarget{}, nil, err
	}
	if len(pages) == 0 {
		created, err := c.openNewTab(ctx, "about:blank")
		if err != nil {
			return cdpTarget{}, nil, err
		}
		pages = []cdpTarget{created}
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.activeTarget != "" {
		for _, p := range pages {
			if p.ID == c.activeTarget {
				return p, pages, nil
			}
		}
	}
	c.activeTarget = pages[0].ID
	return pages[0], pages, nil
}

func (c *CDPController) openNewTab(ctx context.Context, targetURL string) (cdpTarget, error) {
	endpoint := c.baseURL + "/json/new"
	if strings.TrimSpace(targetURL) != "" {
		endpoint += "?" + url.QueryEscape(strings.TrimSpace(targetURL))
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPut, endpoint, nil)
	if err != nil {
		return cdpTarget{}, err
	}
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return cdpTarget{}, err
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusMethodNotAllowed {
		// Older Chromium versions accept GET /json/new
		req2, _ := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
		resp2, err2 := c.httpClient.Do(req2)
		if err2 != nil {
			return cdpTarget{}, err2
		}
		defer resp2.Body.Close()
		var t cdpTarget
		if err := json.NewDecoder(resp2.Body).Decode(&t); err != nil {
			return cdpTarget{}, err
		}
		return t, nil
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		b, _ := io.ReadAll(resp.Body)
		return cdpTarget{}, fmt.Errorf("cdp /json/new HTTP %d: %s", resp.StatusCode, string(b))
	}
	var t cdpTarget
	if err := json.NewDecoder(resp.Body).Decode(&t); err != nil {
		return cdpTarget{}, err
	}
	return t, nil
}

func (c *CDPController) activateTab(ctx context.Context, targetID string) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, c.baseURL+"/json/activate/"+url.PathEscape(targetID), nil)
	if err != nil {
		return err
	}
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return err
	}
	_ = resp.Body.Close()
	c.mu.Lock()
	c.activeTarget = targetID
	c.mu.Unlock()
	return nil
}

func (c *CDPController) closeTab(ctx context.Context, targetID string) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, c.baseURL+"/json/close/"+url.PathEscape(targetID), nil)
	if err != nil {
		return err
	}
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return err
	}
	_ = resp.Body.Close()
	c.mu.Lock()
	if c.activeTarget == targetID {
		c.activeTarget = ""
	}
	c.mu.Unlock()
	return nil
}

func (c *CDPController) ListTabs(ctx context.Context) ([]BrowserTab, error) {
	active, pages, err := c.resolveActiveTarget(ctx)
	if err != nil {
		return nil, err
	}
	tabs := make([]BrowserTab, 0, len(pages))
	for _, p := range pages {
		tabs = append(tabs, BrowserTab{
			TargetID: p.ID,
			Title:    p.Title,
			URL:      p.URL,
			Active:   p.ID == active.ID,
		})
	}
	return tabs, nil
}

func (c *CDPController) Navigate(ctx context.Context, req BrowserNavigateRequest) (BrowserNavigateResponse, error) {
	action := strings.ToLower(strings.TrimSpace(req.Action))
	if action == "" {
		action = "goto"
	}

	switch action {
	case "new_tab":
		targetURL := strings.TrimSpace(req.URL)
		if targetURL == "" {
			targetURL = "about:blank"
		}
		t, err := c.openNewTab(ctx, targetURL)
		if err != nil {
			return BrowserNavigateResponse{}, err
		}
		_ = c.activateTab(ctx, t.ID)
	case "switch_tab":
		if strings.TrimSpace(req.TargetID) == "" {
			return BrowserNavigateResponse{}, errors.New("targetId is required for switch_tab")
		}
		if err := c.activateTab(ctx, strings.TrimSpace(req.TargetID)); err != nil {
			return BrowserNavigateResponse{}, err
		}
	case "close_tab":
		id := strings.TrimSpace(req.TargetID)
		if id == "" {
			active, _, err := c.resolveActiveTarget(ctx)
			if err != nil {
				return BrowserNavigateResponse{}, err
			}
			id = active.ID
		}
		if err := c.closeTab(ctx, id); err != nil {
			return BrowserNavigateResponse{}, err
		}
	case "goto":
		targetURL := strings.TrimSpace(req.URL)
		if targetURL == "" {
			return BrowserNavigateResponse{}, errors.New("url is required for goto")
		}
		active, _, err := c.resolveActiveTarget(ctx)
		if err != nil {
			return BrowserNavigateResponse{}, err
		}
		if _, err := c.navigateAndWaitLoad(ctx, active.WebSocketDebuggerURL, targetURL); err != nil {
			return BrowserNavigateResponse{}, err
		}
	case "back":
		active, _, err := c.resolveActiveTarget(ctx)
		if err != nil {
			return BrowserNavigateResponse{}, err
		}
		_, err = c.evalInTarget(ctx, active.WebSocketDebuggerURL, "history.back(); true")
		if err != nil {
			return BrowserNavigateResponse{}, err
		}
	case "forward":
		active, _, err := c.resolveActiveTarget(ctx)
		if err != nil {
			return BrowserNavigateResponse{}, err
		}
		_, err = c.evalInTarget(ctx, active.WebSocketDebuggerURL, "history.forward(); true")
		if err != nil {
			return BrowserNavigateResponse{}, err
		}
	case "reload":
		active, _, err := c.resolveActiveTarget(ctx)
		if err != nil {
			return BrowserNavigateResponse{}, err
		}
		if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Page.reload", map[string]any{}); err != nil {
			return BrowserNavigateResponse{}, err
		}
	default:
		return BrowserNavigateResponse{}, fmt.Errorf("unsupported navigate action: %s", action)
	}

	active, pages, err := c.resolveActiveTarget(ctx)
	if err != nil {
		return BrowserNavigateResponse{}, err
	}
	tabs := make([]BrowserTab, 0, len(pages))
	for _, p := range pages {
		tabs = append(tabs, BrowserTab{
			TargetID: p.ID,
			Title:    p.Title,
			URL:      p.URL,
			Active:   p.ID == active.ID,
		})
	}
	return BrowserNavigateResponse{
		OK:       true,
		TargetID: active.ID,
		URL:      active.URL,
		Title:    active.Title,
		Tabs:     tabs,
	}, nil
}

func (c *CDPController) Snapshot(ctx context.Context, req BrowserSnapshotRequest) (BrowserSnapshotResponse, error) {
	active, _, err := c.resolveActiveTarget(ctx)
	if err != nil {
		return BrowserSnapshotResponse{}, err
	}
	maxEls := req.MaxElements
	if maxEls <= 0 || maxEls > 300 {
		maxEls = 120
	}
	maxText := req.MaxTextChars
	if maxText <= 0 || maxText > 32000 {
		maxText = 6000
	}

	// Deterministic interactive DOM + ARIA role indexer assigning data-yuki-ref="e1", "e2", ...
	script := fmt.Sprintf(`(() => {
  const MAX_ELS = %d;
  const MAX_TEXT = %d;
  const selector = 'a[href],button,input,textarea,select,[role="button"],[role="link"],[role="textbox"],[role="tab"],[role="menuitem"],[role="checkbox"],[role="radio"],[contenteditable="true"],[onclick]';
  const nodes = Array.from(document.querySelectorAll(selector));
  const elements = [];
  let idx = 0;
  for (const el of nodes) {
    if (elements.length >= MAX_ELS) break;
    const rect = el.getBoundingClientRect();
    if (!rect || rect.width <= 0 || rect.height <= 0) continue;
    const style = window.getComputedStyle(el);
    if (style && (style.visibility === 'hidden' || style.display === 'none')) continue;
    idx++;
    const ref = 'e' + idx;
    el.setAttribute('data-yuki-ref', ref);
    const tag = (el.tagName || '').toLowerCase();
    const role = el.getAttribute('role') || (tag === 'a' ? 'link' : tag === 'button' ? 'button' : tag === 'input' ? (el.type || 'textbox') : tag);
    const name = (el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.innerText || el.value || el.getAttribute('title') || '').trim().replace(/\s+/g, ' ').slice(0, 120);
    const val = (tag === 'input' || tag === 'textarea' || tag === 'select') ? String(el.value || '').slice(0, 120) : '';
    const href = tag === 'a' ? String(el.href || '').slice(0, 200) : '';
    elements.push({
      ref,
      role,
      tag,
      name,
      value: val,
      href,
      disabled: Boolean(el.disabled || el.getAttribute('aria-disabled') === 'true'),
      x: Math.round(rect.left + rect.width / 2),
      y: Math.round(rect.top + rect.height / 2),
      width: Math.round(rect.width),
      height: Math.round(rect.height),
    });
  }
  const bodyText = (document.body && document.body.innerText ? document.body.innerText : '').trim().replace(/\n{3,}/g, '\n\n').slice(0, MAX_TEXT);
  return {
    url: location.href,
    title: document.title || '',
    elements,
    textSummary: bodyText,
  };
})()`, maxEls, maxText)

	rawVal, err := c.evalInTarget(ctx, active.WebSocketDebuggerURL, script)
	if err != nil {
		return BrowserSnapshotResponse{}, err
	}

	var snap BrowserSnapshotResponse
	if err := json.Unmarshal(rawVal, &snap); err != nil {
		return BrowserSnapshotResponse{}, fmt.Errorf("failed to parse snapshot payload: %w", err)
	}
	snap.TargetID = active.ID
	if snap.URL == "" {
		snap.URL = active.URL
	}
	if snap.Title == "" {
		snap.Title = active.Title
	}
	if snap.Elements == nil {
		snap.Elements = []BrowserElement{}
	}

	if req.IncludeScreenshot {
		shotRaw, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Page.captureScreenshot", map[string]any{
			"format": "png",
		})
		if err == nil {
			var shot struct {
				Data string `json:"data"`
			}
			if json.Unmarshal(shotRaw, &shot) == nil {
				snap.ScreenshotBase64 = shot.Data
			}
		}
	}
	return snap, nil
}

func (c *CDPController) Act(ctx context.Context, req BrowserActRequest) (BrowserActResponse, error) {
	active, _, err := c.resolveActiveTarget(ctx)
	if err != nil {
		return BrowserActResponse{}, err
	}
	action := strings.ToLower(strings.TrimSpace(req.Action))
	if action == "" {
		return BrowserActResponse{}, errors.New("action is required")
	}

	if action == "wait" {
		ms := req.WaitMs
		if ms <= 0 {
			ms = 500
		}
		if ms > 15000 {
			ms = 15000
		}
		select {
		case <-ctx.Done():
			return BrowserActResponse{}, ctx.Err()
		case <-time.After(time.Duration(ms) * time.Millisecond):
		}
		return c.currentActStatus(ctx, active, fmt.Sprintf("waited %dms", ms))
	}

	if action == "scroll" {
		dy := req.DeltaY
		if dy == 0 {
			dy = 500
		}
		_, err := c.evalInTarget(ctx, active.WebSocketDebuggerURL, fmt.Sprintf("window.scrollBy(0, %d); true", dy))
		if err != nil {
			return BrowserActResponse{}, err
		}
		return c.currentActStatus(ctx, active, fmt.Sprintf("scrolled by %dpx", dy))
	}

	if action == "press" {
		key := strings.TrimSpace(req.Key)
		if key == "" {
			return BrowserActResponse{}, errors.New("key is required for press")
		}
		if err := c.dispatchKey(ctx, active.WebSocketDebuggerURL, key); err != nil {
			return BrowserActResponse{}, err
		}
		return c.currentActStatus(ctx, active, "pressed "+key)
	}

	// Element-targeted actions: resolve by ref (data-yuki-ref) or CSS selector.
	cssSel := strings.TrimSpace(req.Selector)
	if strings.TrimSpace(req.Ref) != "" {
		cssSel = fmt.Sprintf(`[data-yuki-ref="%s"]`, strings.ReplaceAll(strings.TrimSpace(req.Ref), `"`, `\"`))
	}
	if cssSel == "" {
		return BrowserActResponse{}, fmt.Errorf("ref or selector is required for action %q", action)
	}
	selJSON, _ := json.Marshal(cssSel)

	switch action {
	case "click", "hover":
		pt, err := c.locateElementCenter(ctx, active.WebSocketDebuggerURL, string(selJSON))
		if err != nil {
			return BrowserActResponse{}, err
		}
		if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.dispatchMouseEvent", map[string]any{
			"type": "mouseMoved", "x": pt.X, "y": pt.Y, "button": "none", "clickCount": 0,
		}); err != nil {
			return BrowserActResponse{}, err
		}
		if action == "click" {
			if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.dispatchMouseEvent", map[string]any{
				"type": "mousePressed", "x": pt.X, "y": pt.Y, "button": "left", "clickCount": 1,
			}); err != nil {
				return BrowserActResponse{}, err
			}
			if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.dispatchMouseEvent", map[string]any{
				"type": "mouseReleased", "x": pt.X, "y": pt.Y, "button": "left", "clickCount": 1,
			}); err != nil {
				return BrowserActResponse{}, err
			}
		}
		return c.currentActStatus(ctx, active, action+" succeeded")

	case "fill", "type":
		pt, err := c.locateElementCenter(ctx, active.WebSocketDebuggerURL, string(selJSON))
		if err != nil {
			return BrowserActResponse{}, err
		}
		// Focus element and clear if fill
		clearJS := ""
		if action == "fill" {
			clearJS = "if ('value' in el) { el.value = ''; el.dispatchEvent(new Event('input', {bubbles:true})); }"
		}
		focusScript := fmt.Sprintf(`(() => { const el = document.querySelector(%s); if (!el) return false; el.focus(); %s return true; })()`, string(selJSON), clearJS)
		_, _ = c.evalInTarget(ctx, active.WebSocketDebuggerURL, focusScript)
		_, _ = c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.dispatchMouseEvent", map[string]any{
			"type": "mousePressed", "x": pt.X, "y": pt.Y, "button": "left", "clickCount": 1,
		})
		_, _ = c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.dispatchMouseEvent", map[string]any{
			"type": "mouseReleased", "x": pt.X, "y": pt.Y, "button": "left", "clickCount": 1,
		})
		if req.Text != "" {
			if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.insertText", map[string]any{
				"text": req.Text,
			}); err != nil {
				return BrowserActResponse{}, err
			}
		}
		return c.currentActStatus(ctx, active, action+" succeeded")

	case "select":
		valJSON, _ := json.Marshal(req.Value)
		selectScript := fmt.Sprintf(`(() => {
  const el = document.querySelector(%s);
  if (!el) throw new Error('element not found');
  el.value = %s;
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
  return true;
})()`, string(selJSON), string(valJSON))
		if _, err := c.evalInTarget(ctx, active.WebSocketDebuggerURL, selectScript); err != nil {
			return BrowserActResponse{}, err
		}
		return c.currentActStatus(ctx, active, "select succeeded")

	default:
		return BrowserActResponse{}, fmt.Errorf("unsupported browser action: %s", action)
	}
}

func (c *CDPController) Eval(ctx context.Context, req BrowserEvalRequest) (BrowserEvalResponse, error) {
	if strings.TrimSpace(req.Expression) == "" {
		return BrowserEvalResponse{OK: false, Error: "expression is required"}, nil
	}
	active, _, err := c.resolveActiveTarget(ctx)
	if err != nil {
		return BrowserEvalResponse{}, err
	}
	raw, err := c.evalInTarget(ctx, active.WebSocketDebuggerURL, req.Expression)
	if err != nil {
		return BrowserEvalResponse{OK: false, Error: err.Error()}, nil
	}
	return BrowserEvalResponse{OK: true, Result: raw}, nil
}

type point struct {
	X float64 `json:"x"`
	Y float64 `json:"y"`
}

func (c *CDPController) locateElementCenter(ctx context.Context, wsURL string, selJSON string) (point, error) {
	script := fmt.Sprintf(`(() => {
  const el = document.querySelector(%s);
  if (!el) throw new Error('element not found');
  el.scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' });
  const r = el.getBoundingClientRect();
  return { x: r.left + r.width / 2, y: r.top + r.height / 2 };
})()`, selJSON)
	raw, err := c.evalInTarget(ctx, wsURL, script)
	if err != nil {
		return point{}, err
	}
	var pt point
	if err := json.Unmarshal(raw, &pt); err != nil {
		return point{}, err
	}
	return pt, nil
}

func (c *CDPController) dispatchKey(ctx context.Context, wsURL string, key string) error {
	paramsDown := map[string]any{"type": "keyDown", "key": key}
	paramsUp := map[string]any{"type": "keyUp", "key": key}
	switch strings.ToLower(key) {
	case "enter":
		paramsDown["key"] = "Enter"
		paramsDown["code"] = "Enter"
		paramsDown["windowsVirtualKeyCode"] = 13
		paramsDown["text"] = "\r"
		paramsUp["key"] = "Enter"
		paramsUp["code"] = "Enter"
		paramsUp["windowsVirtualKeyCode"] = 13
	case "tab":
		paramsDown["key"] = "Tab"
		paramsDown["code"] = "Tab"
		paramsDown["windowsVirtualKeyCode"] = 9
		paramsUp["key"] = "Tab"
		paramsUp["code"] = "Tab"
		paramsUp["windowsVirtualKeyCode"] = 9
	case "escape", "esc":
		paramsDown["key"] = "Escape"
		paramsDown["code"] = "Escape"
		paramsDown["windowsVirtualKeyCode"] = 27
		paramsUp["key"] = "Escape"
		paramsUp["code"] = "Escape"
		paramsUp["windowsVirtualKeyCode"] = 27
	case "backspace":
		paramsDown["key"] = "Backspace"
		paramsDown["code"] = "Backspace"
		paramsDown["windowsVirtualKeyCode"] = 8
		paramsUp["key"] = "Backspace"
		paramsUp["code"] = "Backspace"
		paramsUp["windowsVirtualKeyCode"] = 8
	}
	if _, err := c.callCDP(ctx, wsURL, "Input.dispatchKeyEvent", paramsDown); err != nil {
		return err
	}
	_, err := c.callCDP(ctx, wsURL, "Input.dispatchKeyEvent", paramsUp)
	return err
}

func (c *CDPController) currentActStatus(ctx context.Context, active cdpTarget, message string) (BrowserActResponse, error) {
	raw, err := c.evalInTarget(ctx, active.WebSocketDebuggerURL, "({ url: location.href, title: document.title || '' })")
	if err == nil {
		var meta struct {
			URL   string `json:"url"`
			Title string `json:"title"`
		}
		if json.Unmarshal(raw, &meta) == nil {
			return BrowserActResponse{OK: true, URL: meta.URL, Title: meta.Title, Message: message}, nil
		}
	}
	return BrowserActResponse{OK: true, URL: active.URL, Title: active.Title, Message: message}, nil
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
			// Ignore asynchronous CDP events while awaiting our command response.
			continue
		}
		if resp.Error != nil {
			return nil, fmt.Errorf("cdp %s error %d: %s", method, resp.Error.Code, resp.Error.Message)
		}
		return resp.Result, nil
	}
}
