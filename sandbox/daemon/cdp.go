package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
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
	Ref        string  `json:"ref"`
	Role       string  `json:"role"`
	Tag        string  `json:"tag"`
	Name       string  `json:"name"`
	Value      string  `json:"value,omitempty"`
	Href       string  `json:"href,omitempty"`
	Disabled   bool    `json:"disabled,omitempty"`
	InViewport bool    `json:"inViewport,omitempty"`
	FrameDepth int     `json:"frameDepth,omitempty"`
	X          float64 `json:"x"`
	Y          float64 `json:"y"`
	Width      float64 `json:"width"`
	Height     float64 `json:"height"`
}

type BrowserViewport struct {
	Width        int `json:"width"`
	Height       int `json:"height"`
	ScrollX      int `json:"scrollX"`
	ScrollY      int `json:"scrollY"`
	ScrollHeight int `json:"scrollHeight"`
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
	IncludeScreenshot bool   `json:"includeScreenshot"`
	ScreenshotFormat  string `json:"screenshotFormat,omitempty"`
	MaxElements       int    `json:"maxElements"`
	MaxTextChars      int    `json:"maxTextChars"`
}

type BrowserSnapshotResponse struct {
	TargetID           string                `json:"targetId"`
	URL                string                `json:"url"`
	Title              string                `json:"title"`
	Elements           []BrowserElement      `json:"elements"`
	TextSummary        string                `json:"textSummary"`
	Viewport           *BrowserViewport      `json:"viewport,omitempty"`
	LastDialog         *BrowserDialogInfo    `json:"lastDialog,omitempty"`
	ConsoleErrors      []string              `json:"consoleErrors,omitempty"`
	RecentDownloads    []BrowserDownloadInfo `json:"recentDownloads,omitempty"`
	ScreenshotBase64   string                `json:"screenshotBase64,omitempty"`
	ScreenshotMimeType string                `json:"screenshotMimeType,omitempty"`
}

type BrowserActRequest struct {
	Action     string   `json:"action"`
	Ref        string   `json:"ref,omitempty"`
	Selector   string   `json:"selector,omitempty"`
	TargetRef  string   `json:"targetRef,omitempty"`
	Text       string   `json:"text,omitempty"`
	Key        string   `json:"key,omitempty"`
	Value      string   `json:"value,omitempty"`
	FilePath   string   `json:"filePath,omitempty"`
	X          *float64 `json:"x,omitempty"`
	Y          *float64 `json:"y,omitempty"`
	ToX        *float64 `json:"toX,omitempty"`
	ToY        *float64 `json:"toY,omitempty"`
	DeltaX     int      `json:"deltaX,omitempty"`
	DeltaY     int      `json:"deltaY,omitempty"`
	WaitMs     int      `json:"waitMs,omitempty"`
	Accept     *bool    `json:"accept,omitempty"`
	PromptText string   `json:"promptText,omitempty"`
}

type BrowserActResponse struct {
	OK              bool                  `json:"ok"`
	URL             string                `json:"url"`
	Title           string                `json:"title"`
	Message         string                `json:"message"`
	NewTabs         []BrowserTab          `json:"newTabs,omitempty"`
	LastDialog      *BrowserDialogInfo    `json:"lastDialog,omitempty"`
	RecentDownloads []BrowserDownloadInfo `json:"recentDownloads,omitempty"`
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
	baseURL         string
	workspaceDir    string
	downloadsDir    string
	allowPrivateNav bool
	httpClient      *http.Client
	dialer          *websocket.Dialer
	mu              sync.Mutex
	activeTarget    string
	sessions        map[string]*cdpSession
	navWaitTimeout  time.Duration
	seq             atomic.Int64
}

func NewCDPController(baseURL string) *CDPController {
	return NewCDPControllerWithOptions(baseURL, "", false)
}

func NewCDPControllerWithOptions(baseURL string, workspaceDir string, allowPrivateNav bool) *CDPController {
	trimmed := strings.TrimRight(strings.TrimSpace(baseURL), "/")
	if trimmed == "" {
		trimmed = "http://127.0.0.1:9222"
	}
	dlDir := ""
	if strings.TrimSpace(workspaceDir) != "" {
		dlDir = filepath.Join(strings.TrimSpace(workspaceDir), "downloads")
		_ = os.MkdirAll(dlDir, 0o755)
	}
	return &CDPController{
		baseURL:         trimmed,
		workspaceDir:    strings.TrimSpace(workspaceDir),
		downloadsDir:    dlDir,
		allowPrivateNav: allowPrivateNav,
		httpClient:      &http.Client{Timeout: 15 * time.Second},
		dialer:          &websocket.Dialer{HandshakeTimeout: 10 * time.Second},
		sessions:        make(map[string]*cdpSession),
		navWaitTimeout:  4 * time.Second,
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

func (c *CDPController) InsertTextActive(ctx context.Context, text string) error {
	if text == "" {
		return nil
	}
	active, _, err := c.resolveActiveTarget(ctx)
	if err != nil {
		return err
	}
	_, err = c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.insertText", map[string]any{"text": text})
	return err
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
		if err := ValidateNavURL(targetURL, c.allowPrivateNav); err != nil {
			return BrowserNavigateResponse{}, err
		}
		t, err := c.openNewTab(ctx, targetURL)
		if err != nil {
			return BrowserNavigateResponse{}, err
		}
		_ = c.activateTab(ctx, t.ID)
		if targetURL != "about:blank" && t.WebSocketDebuggerURL != "" {
			sess := c.sessionFor(t.WebSocketDebuggerURL)
			sess.mu.Lock()
			if c.ensureSessionConnLocked(ctx, t.WebSocketDebuggerURL, sess) == nil {
				c.ensureDomainsEnabledLocked(ctx, t.WebSocketDebuggerURL, sess)
				c.waitLoadEventLocked(ctx, sess)
			}
			sess.mu.Unlock()
		}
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
		if err := ValidateNavURL(targetURL, c.allowPrivateNav); err != nil {
			return BrowserNavigateResponse{}, err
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
		if _, err := c.runNavCommandAndWaitLoad(ctx, active.WebSocketDebuggerURL, "Runtime.evaluate", map[string]any{
			"expression": "history.back(); true", "returnByValue": true,
		}); err != nil {
			return BrowserNavigateResponse{}, err
		}
	case "forward":
		active, _, err := c.resolveActiveTarget(ctx)
		if err != nil {
			return BrowserNavigateResponse{}, err
		}
		if _, err := c.runNavCommandAndWaitLoad(ctx, active.WebSocketDebuggerURL, "Runtime.evaluate", map[string]any{
			"expression": "history.forward(); true", "returnByValue": true,
		}); err != nil {
			return BrowserNavigateResponse{}, err
		}
	case "reload":
		active, _, err := c.resolveActiveTarget(ctx)
		if err != nil {
			return BrowserNavigateResponse{}, err
		}
		if _, err := c.runNavCommandAndWaitLoad(ctx, active.WebSocketDebuggerURL, "Page.reload", map[string]any{}); err != nil {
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
	sess := c.sessionFor(active.WebSocketDebuggerURL)
	sess.mu.Lock()
	if c.ensureSessionConnLocked(ctx, active.WebSocketDebuggerURL, sess) == nil {
		c.ensureDomainsEnabledLocked(ctx, active.WebSocketDebuggerURL, sess)
	}
	sess.mu.Unlock()

	maxEls := req.MaxElements
	if maxEls <= 0 || maxEls > 300 {
		maxEls = 120
	}
	maxText := req.MaxTextChars
	if maxText <= 0 || maxText > 32000 {
		maxText = 6000
	}

	// In-memory WeakRef/Map element registry (zero DOM mutation) that recursively traverses
	// open Shadow DOM trees and same-origin iframes, prioritizing elements visible in viewport.
	script := fmt.Sprintf(`(() => {
  const MAX_ELS = %d;
  const MAX_TEXT = %d;
  const vw = window.innerWidth || 1440;
  const vh = window.innerHeight || 900;
  const selector = 'a[href],button,input,textarea,select,[role="button"],[role="link"],[role="textbox"],[role="combobox"],[role="tab"],[role="menuitem"],[role="checkbox"],[role="radio"],[role="switch"],[contenteditable="true"],[contenteditable=""],[onclick],summary';
  const refMap = new Map();
  const candidates = [];
  const seen = new Set();

  function walkRoot(root, offsetX, offsetY, depth) {
    if (!root || depth > 4) return;
    let nodes = [];
    try { nodes = Array.from(root.querySelectorAll(selector)); } catch (_) { nodes = []; }
    for (const el of nodes) {
      if (seen.has(el)) continue;
      seen.add(el);
      const rect = el.getBoundingClientRect();
      if (!rect || rect.width <= 0 || rect.height <= 0) continue;
      const win = (el.ownerDocument && el.ownerDocument.defaultView) || window;
      const style = win.getComputedStyle(el);
      if (style && (style.visibility === 'hidden' || style.display === 'none' || parseFloat(style.opacity || '1') === 0)) continue;
      const cx = rect.left + offsetX + rect.width / 2;
      const cy = rect.top + offsetY + rect.height / 2;
      const inViewport = cx >= 0 && cx <= vw && cy >= 0 && cy <= vh;
      candidates.push({ el, rect, cx, cy, inViewport, depth });
    }
    let allEls = [];
    try { allEls = Array.from(root.querySelectorAll('*')); } catch (_) { allEls = []; }
    for (const node of allEls) {
      if (node.shadowRoot) {
        walkRoot(node.shadowRoot, offsetX, offsetY, depth + 1);
      }
      if (node.tagName === 'IFRAME') {
        try {
          const doc = node.contentDocument;
          if (doc && doc.documentElement) {
            const ir = node.getBoundingClientRect();
            if (ir && ir.width > 0 && ir.height > 0) {
              walkRoot(doc, offsetX + ir.left, offsetY + ir.top, depth + 1);
            }
          }
        } catch (_) { /* cross-origin iframe */ }
      }
    }
  }

  walkRoot(document, 0, 0, 0);
  candidates.sort((a, b) => {
    if (a.inViewport !== b.inViewport) return a.inViewport ? -1 : 1;
    if (Math.abs(a.cy - b.cy) > 12) return a.cy - b.cy;
    return a.cx - b.cx;
  });

  const elements = [];
  for (let i = 0; i < candidates.length && elements.length < MAX_ELS; i++) {
    const c = candidates[i];
    const el = c.el;
    const ref = 'e' + (elements.length + 1);
    refMap.set(ref, { el, depth: c.depth });
    const tag = (el.tagName || '').toLowerCase();
    const role = el.getAttribute('role') || (tag === 'a' ? 'link' : tag === 'button' ? 'button' : tag === 'input' ? (el.type || 'textbox') : tag);
    const ariaLabel = el.getAttribute('aria-label') || '';
    const placeholder = el.getAttribute('placeholder') || '';
    const titleAttr = el.getAttribute('title') || '';
    const inner = (el.innerText || el.textContent || '').trim();
    const rawName = ariaLabel || placeholder || inner || (tag === 'input' ? (el.value || '') : '') || titleAttr;
    const name = String(rawName).trim().replace(/\s+/g, ' ').slice(0, 120);
    const isPassword = tag === 'input' && String(el.type || '').toLowerCase() === 'password';
    const val = (!isPassword && (tag === 'input' || tag === 'textarea' || tag === 'select'))
      ? String(el.value || '').slice(0, 120) : '';
    const href = tag === 'a' ? String(el.href || '').slice(0, 200) : '';
    elements.push({
      ref,
      role,
      tag,
      name,
      value: val,
      href,
      disabled: Boolean(el.disabled || el.getAttribute('aria-disabled') === 'true'),
      inViewport: c.inViewport,
      frameDepth: c.depth,
      x: Math.round(c.cx),
      y: Math.round(c.cy),
      width: Math.round(c.rect.width),
      height: Math.round(c.rect.height),
    });
  }
  window.__yukiRefMap = refMap;

  const bodyText = (document.body && document.body.innerText ? document.body.innerText : '').trim().replace(/\n{3,}/g, '\n\n').slice(0, MAX_TEXT);
  return {
    url: location.href,
    title: document.title || '',
    elements,
    textSummary: bodyText,
    viewport: {
      width: vw,
      height: vh,
      scrollX: Math.round(window.scrollX || 0),
      scrollY: Math.round(window.scrollY || 0),
      scrollHeight: Math.round((document.documentElement && document.documentElement.scrollHeight) || vh),
    },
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

	dlg, errs, dls := c.sessionDiagnostics(active.WebSocketDebuggerURL)
	snap.LastDialog = dlg
	snap.ConsoleErrors = errs
	snap.RecentDownloads = dls

	if req.IncludeScreenshot {
		format := strings.ToLower(strings.TrimSpace(req.ScreenshotFormat))
		if format != "png" {
			format = "jpeg"
		}
		shotParams := map[string]any{"format": format}
		if format == "jpeg" {
			shotParams["quality"] = 80
		}
		shotRaw, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Page.captureScreenshot", shotParams)
		if err == nil {
			var shot struct {
				Data string `json:"data"`
			}
			if json.Unmarshal(shotRaw, &shot) == nil && shot.Data != "" {
				snap.ScreenshotBase64 = shot.Data
				if format == "png" {
					snap.ScreenshotMimeType = "image/png"
				} else {
					snap.ScreenshotMimeType = "image/jpeg"
				}
			}
		}
	}
	return snap, nil
}
