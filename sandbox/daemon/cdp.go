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
