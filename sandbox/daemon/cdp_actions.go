package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"
)

func (c *CDPController) Act(ctx context.Context, req BrowserActRequest) (BrowserActResponse, error) {
	active, beforePages, err := c.resolveActiveTarget(ctx)
	if err != nil {
		return BrowserActResponse{}, err
	}
	beforeIDs := make(map[string]struct{}, len(beforePages))
	for _, p := range beforePages {
		beforeIDs[p.ID] = struct{}{}
	}

	action := strings.ToLower(strings.TrimSpace(req.Action))
	if action == "" {
		return BrowserActResponse{}, errors.New("action is required")
	}

	switch action {
	case "wait":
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
		return c.buildActStatus(ctx, active, beforeIDs, fmt.Sprintf("waited %dms", ms))

	case "wait_for":
		return c.handleWaitFor(ctx, active, beforeIDs, req)

	case "handle_dialog":
		accept := true
		if req.Accept != nil {
			accept = *req.Accept
		}
		params := map[string]any{"accept": accept}
		if req.PromptText != "" {
			params["promptText"] = req.PromptText
		}
		if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Page.handleJavaScriptDialog", params); err != nil {
			return BrowserActResponse{}, err
		}
		return c.buildActStatus(ctx, active, beforeIDs, "dialog handled")

	case "scroll":
		dy := req.DeltaY
		dx := req.DeltaX
		if dx == 0 && dy == 0 {
			dy = 500
		}
		if strings.TrimSpace(req.Ref) != "" || strings.TrimSpace(req.Selector) != "" {
			script := fmt.Sprintf(`(() => {
  const el = %s;
  if (!el) throw new Error('element not found');
  el.scrollBy(%d, %d);
  return true;
})()`, resolveElementJS(req.Ref, req.Selector), dx, dy)
			if _, err := c.evalInTarget(ctx, active.WebSocketDebuggerURL, script); err != nil {
				return BrowserActResponse{}, err
			}
			return c.buildActStatus(ctx, active, beforeIDs, fmt.Sprintf("scrolled element by (%d,%d)", dx, dy))
		}
		_, err := c.evalInTarget(ctx, active.WebSocketDebuggerURL, fmt.Sprintf("window.scrollBy(%d, %d); true", dx, dy))
		if err != nil {
			return BrowserActResponse{}, err
		}
		return c.buildActStatus(ctx, active, beforeIDs, fmt.Sprintf("scrolled window by (%d,%d)", dx, dy))

	case "press":
		key := strings.TrimSpace(req.Key)
		if key == "" {
			return BrowserActResponse{}, errors.New("key is required for press")
		}
		if err := c.dispatchKeyCombo(ctx, active.WebSocketDebuggerURL, key); err != nil {
			return BrowserActResponse{}, err
		}
		return c.buildActStatus(ctx, active, beforeIDs, "pressed "+key)

	case "click_at":
		if req.X == nil || req.Y == nil {
			return BrowserActResponse{}, errors.New("x and y are required for click_at")
		}
		if err := c.dispatchMouseClick(ctx, active.WebSocketDebuggerURL, *req.X, *req.Y, "left", 1); err != nil {
			return BrowserActResponse{}, err
		}
		return c.buildActStatus(ctx, active, beforeIDs, fmt.Sprintf("clicked at (%.0f,%.0f)", *req.X, *req.Y))

	case "drag":
		return c.handleDrag(ctx, active, beforeIDs, req)

	case "upload_file":
		return c.handleUploadFile(ctx, active, beforeIDs, req)
	}

	// Element-targeted actions: resolve by in-memory refMap (window.__yukiRefMap) or CSS selector.
	if strings.TrimSpace(req.Ref) == "" && strings.TrimSpace(req.Selector) == "" {
		return BrowserActResponse{}, fmt.Errorf("ref or selector is required for action %q", action)
	}
	elExpr := resolveElementJS(req.Ref, req.Selector)

	switch action {
	case "click", "double_click", "right_click", "hover":
		pt, err := c.locateElementCenter(ctx, active.WebSocketDebuggerURL, elExpr)
		if err != nil {
			return BrowserActResponse{}, err
		}
		if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.dispatchMouseEvent", map[string]any{
			"type": "mouseMoved", "x": pt.X, "y": pt.Y, "button": "none", "clickCount": 0,
		}); err != nil {
			return BrowserActResponse{}, err
		}
		switch action {
		case "click":
			if err := c.dispatchMouseClick(ctx, active.WebSocketDebuggerURL, pt.X, pt.Y, "left", 1); err != nil {
				return BrowserActResponse{}, err
			}
		case "double_click":
			if err := c.dispatchMouseClick(ctx, active.WebSocketDebuggerURL, pt.X, pt.Y, "left", 1); err != nil {
				return BrowserActResponse{}, err
			}
			if err := c.dispatchMouseClick(ctx, active.WebSocketDebuggerURL, pt.X, pt.Y, "left", 2); err != nil {
				return BrowserActResponse{}, err
			}
		case "right_click":
			if err := c.dispatchMouseClick(ctx, active.WebSocketDebuggerURL, pt.X, pt.Y, "right", 1); err != nil {
				return BrowserActResponse{}, err
			}
		}
		return c.buildActStatus(ctx, active, beforeIDs, action+" succeeded")

	case "fill", "type":
		pt, err := c.locateElementCenter(ctx, active.WebSocketDebuggerURL, elExpr)
		if err != nil {
			return BrowserActResponse{}, err
		}
		// Focus element via click + DOM focus
		_ = c.dispatchMouseClick(ctx, active.WebSocketDebuggerURL, pt.X, pt.Y, "left", 1)
		clearBlock := ""
		if action == "fill" {
			// Handles React/Vue controlled inputs (via prototype value setter) AND contenteditable nodes.
			clearBlock = `
if (el.isContentEditable) {
  el.textContent = '';
  el.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'deleteContentBackward' }));
} else if ('value' in el) {
  const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  const desc = Object.getOwnPropertyDescriptor(proto, 'value');
  if (desc && desc.set) { desc.set.call(el, ''); } else { el.value = ''; }
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
}`
		}
		focusScript := fmt.Sprintf(`(() => {
  const el = %s;
  if (!el) return false;
  el.focus();
  %s
  return true;
})()`, elExpr, clearBlock)
		_, _ = c.evalInTarget(ctx, active.WebSocketDebuggerURL, focusScript)
		if action == "fill" {
			// Also run Ctrl+A + Backspace so editors with custom state models clear cleanly.
			_ = c.dispatchKeyCombo(ctx, active.WebSocketDebuggerURL, "Control+a")
			_ = c.dispatchKeyCombo(ctx, active.WebSocketDebuggerURL, "Backspace")
		}
		if req.Text != "" {
			if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.insertText", map[string]any{
				"text": req.Text,
			}); err != nil {
				return BrowserActResponse{}, err
			}
		}
		return c.buildActStatus(ctx, active, beforeIDs, action+" succeeded")

	case "select":
		valJSON, _ := json.Marshal(req.Value)
		selectScript := fmt.Sprintf(`(() => {
  const el = %s;
  if (!el) throw new Error('element not found');
  const wanted = %s;
  let matched = false;
  if (el.options) {
    for (const opt of el.options) {
      if (opt.value === wanted || (opt.text || '').trim() === wanted) {
        el.value = opt.value;
        matched = true;
        break;
      }
    }
  }
  if (!matched) el.value = wanted;
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
  return true;
})()`, elExpr, string(valJSON))
		if _, err := c.evalInTarget(ctx, active.WebSocketDebuggerURL, selectScript); err != nil {
			return BrowserActResponse{}, err
		}
		return c.buildActStatus(ctx, active, beforeIDs, "select succeeded")

	default:
		return BrowserActResponse{}, fmt.Errorf("unsupported browser action: %s", action)
	}
}

func (c *CDPController) handleWaitFor(
	ctx context.Context,
	active cdpTarget,
	beforeIDs map[string]struct{},
	req BrowserActRequest,
) (BrowserActResponse, error) {
	timeoutMs := req.WaitMs
	if timeoutMs <= 0 {
		timeoutMs = 5000
	}
	if timeoutMs > 15000 {
		timeoutMs = 15000
	}
	deadline := time.Now().Add(time.Duration(timeoutMs) * time.Millisecond)
	sel := strings.TrimSpace(req.Selector)
	txt := strings.TrimSpace(req.Text)
	if sel == "" && txt == "" {
		return BrowserActResponse{}, errors.New("selector or text is required for wait_for")
	}

	selJSON, _ := json.Marshal(sel)
	txtJSON, _ := json.Marshal(txt)
	checkScript := fmt.Sprintf(`(() => {
  const sel = %s;
  const txt = %s;
  if (sel && !document.querySelector(sel)) return false;
  if (txt && !(document.body && (document.body.innerText || '').includes(txt))) return false;
  return true;
})()`, string(selJSON), string(txtJSON))

	for time.Now().Before(deadline) {
		raw, err := c.evalInTarget(ctx, active.WebSocketDebuggerURL, checkScript)
		if err == nil && strings.TrimSpace(string(raw)) == "true" {
			return c.buildActStatus(ctx, active, beforeIDs, "wait_for matched")
		}
		select {
		case <-ctx.Done():
			return BrowserActResponse{}, ctx.Err()
		case <-time.After(200 * time.Millisecond):
		}
	}
	return BrowserActResponse{}, fmt.Errorf("wait_for timed out after %dms", timeoutMs)
}

func (c *CDPController) handleDrag(
	ctx context.Context,
	active cdpTarget,
	beforeIDs map[string]struct{},
	req BrowserActRequest,
) (BrowserActResponse, error) {
	var from, to point
	var err error
	if req.X != nil && req.Y != nil {
		from = point{X: *req.X, Y: *req.Y}
	} else if strings.TrimSpace(req.Ref) != "" || strings.TrimSpace(req.Selector) != "" {
		from, err = c.locateElementCenter(ctx, active.WebSocketDebuggerURL, resolveElementJS(req.Ref, req.Selector))
		if err != nil {
			return BrowserActResponse{}, err
		}
	} else {
		return BrowserActResponse{}, errors.New("drag requires source (ref/selector or x/y)")
	}

	if req.ToX != nil && req.ToY != nil {
		to = point{X: *req.ToX, Y: *req.ToY}
	} else if strings.TrimSpace(req.TargetRef) != "" {
		to, err = c.locateElementCenter(ctx, active.WebSocketDebuggerURL, resolveElementJS(req.TargetRef, ""))
		if err != nil {
			return BrowserActResponse{}, err
		}
	} else {
		return BrowserActResponse{}, errors.New("drag requires destination (targetRef or toX/toY)")
	}

	_, _ = c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.dispatchMouseEvent", map[string]any{
		"type": "mouseMoved", "x": from.X, "y": from.Y, "button": "none", "clickCount": 0,
	})
	if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.dispatchMouseEvent", map[string]any{
		"type": "mousePressed", "x": from.X, "y": from.Y, "button": "left", "clickCount": 1,
	}); err != nil {
		return BrowserActResponse{}, err
	}
	steps := 8
	for i := 1; i <= steps; i++ {
		t := float64(i) / float64(steps)
		nx := from.X + (to.X-from.X)*t
		ny := from.Y + (to.Y-from.Y)*t
		_, _ = c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.dispatchMouseEvent", map[string]any{
			"type": "mouseMoved", "x": nx, "y": ny, "button": "left", "buttons": 1,
		})
	}
	if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Input.dispatchMouseEvent", map[string]any{
		"type": "mouseReleased", "x": to.X, "y": to.Y, "button": "left", "clickCount": 1,
	}); err != nil {
		return BrowserActResponse{}, err
	}
	return c.buildActStatus(ctx, active, beforeIDs, "drag succeeded")
}

func (c *CDPController) handleUploadFile(
	ctx context.Context,
	active cdpTarget,
	beforeIDs map[string]struct{},
	req BrowserActRequest,
) (BrowserActResponse, error) {
	if strings.TrimSpace(req.FilePath) == "" {
		return BrowserActResponse{}, errors.New("filePath is required for upload_file")
	}
	if strings.TrimSpace(req.Ref) == "" && strings.TrimSpace(req.Selector) == "" {
		return BrowserActResponse{}, errors.New("ref or selector is required for upload_file")
	}
	safeFile, err := resolveSafeWorkspaceFile(c.workspaceDir, req.FilePath)
	if err != nil {
		return BrowserActResponse{}, err
	}

	elExpr := resolveElementJS(req.Ref, req.Selector)
	evalRaw, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "Runtime.evaluate", map[string]any{
		"expression":    fmt.Sprintf("(() => { const el = %s; if (!el) throw new Error('element not found'); return el; })()", elExpr),
		"returnByValue": false,
	})
	if err != nil {
		return BrowserActResponse{}, err
	}
	var objEnv struct {
		Result struct {
			ObjectID string `json:"objectId"`
		} `json:"result"`
	}
	if err := json.Unmarshal(evalRaw, &objEnv); err != nil || objEnv.Result.ObjectID == "" {
		return BrowserActResponse{}, errors.New("failed to resolve file input element objectId")
	}
	_, _ = c.callCDP(ctx, active.WebSocketDebuggerURL, "DOM.getDocument", map[string]any{"depth": 0})
	nodeRaw, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "DOM.requestNode", map[string]any{
		"objectId": objEnv.Result.ObjectID,
	})
	if err != nil {
		return BrowserActResponse{}, err
	}
	var nodeEnv struct {
		NodeID int `json:"nodeId"`
	}
	if err := json.Unmarshal(nodeRaw, &nodeEnv); err != nil || nodeEnv.NodeID <= 0 {
		return BrowserActResponse{}, errors.New("failed to resolve DOM nodeId for file input")
	}
	if _, err := c.callCDP(ctx, active.WebSocketDebuggerURL, "DOM.setFileInputFiles", map[string]any{
		"nodeId": nodeEnv.NodeID,
		"files":  []string{safeFile},
	}); err != nil {
		return BrowserActResponse{}, err
	}
	return c.buildActStatus(ctx, active, beforeIDs, "uploaded "+req.FilePath)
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

// resolveElementJS returns a JS expression resolving an element from window.__yukiRefMap
// (preferred, zero DOM mutation, works across Shadow DOM & same-origin iframes) or CSS selector.
func resolveElementJS(ref string, selector string) string {
	trimmedRef := strings.TrimSpace(ref)
	if trimmedRef != "" {
		refJSON, _ := json.Marshal(trimmedRef)
		return fmt.Sprintf(`((window.__yukiRefMap && window.__yukiRefMap.get(%s) && window.__yukiRefMap.get(%s).el) || document.querySelector('[data-yuki-ref=' + JSON.stringify(%s) + ']'))`,
			string(refJSON), string(refJSON), string(refJSON))
	}
	selJSON, _ := json.Marshal(strings.TrimSpace(selector))
	return fmt.Sprintf("document.querySelector(%s)", string(selJSON))
}

func (c *CDPController) locateElementCenter(ctx context.Context, wsURL string, elExpr string) (point, error) {
	script := fmt.Sprintf(`(() => {
  const el = %s;
  if (!el) throw new Error('element not found');
  el.scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' });
  let r = el.getBoundingClientRect();
  let ox = 0, oy = 0;
  let win = el.ownerDocument && el.ownerDocument.defaultView;
  while (win && win !== window && win.frameElement) {
    const fr = win.frameElement.getBoundingClientRect();
    ox += fr.left;
    oy += fr.top;
    win = win.parent;
  }
  return { x: ox + r.left + r.width / 2, y: oy + r.top + r.height / 2 };
})()`, elExpr)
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

func (c *CDPController) dispatchMouseClick(ctx context.Context, wsURL string, x, y float64, button string, clickCount int) error {
	if _, err := c.callCDP(ctx, wsURL, "Input.dispatchMouseEvent", map[string]any{
		"type": "mousePressed", "x": x, "y": y, "button": button, "clickCount": clickCount,
	}); err != nil {
		return err
	}
	_, err := c.callCDP(ctx, wsURL, "Input.dispatchMouseEvent", map[string]any{
		"type": "mouseReleased", "x": x, "y": y, "button": button, "clickCount": clickCount,
	})
	return err
}

type keySpec struct {
	key  string
	code string
	vk   int
	text string
}

var knownKeys = map[string]keySpec{
	"enter":      {key: "Enter", code: "Enter", vk: 13, text: "\r"},
	"tab":        {key: "Tab", code: "Tab", vk: 9},
	"escape":     {key: "Escape", code: "Escape", vk: 27},
	"esc":        {key: "Escape", code: "Escape", vk: 27},
	"backspace":  {key: "Backspace", code: "Backspace", vk: 8},
	"delete":     {key: "Delete", code: "Delete", vk: 46},
	"space":      {key: " ", code: "Space", vk: 32, text: " "},
	"arrowup":    {key: "ArrowUp", code: "ArrowUp", vk: 38},
	"arrowdown":  {key: "ArrowDown", code: "ArrowDown", vk: 40},
	"arrowleft":  {key: "ArrowLeft", code: "ArrowLeft", vk: 37},
	"arrowright": {key: "ArrowRight", code: "ArrowRight", vk: 39},
	"home":       {key: "Home", code: "Home", vk: 36},
	"end":        {key: "End", code: "End", vk: 35},
	"pageup":     {key: "PageUp", code: "PageUp", vk: 33},
	"pagedown":   {key: "PageDown", code: "PageDown", vk: 34},
}

func (c *CDPController) dispatchKeyCombo(ctx context.Context, wsURL string, combo string) error {
	parts := strings.Split(combo, "+")
	modifiers := 0
	mainKey := strings.TrimSpace(parts[len(parts)-1])
	for _, mod := range parts[:len(parts)-1] {
		switch strings.ToLower(strings.TrimSpace(mod)) {
		case "alt":
			modifiers |= 1
		case "ctrl", "control":
			modifiers |= 2
		case "meta", "cmd", "command":
			modifiers |= 4
		case "shift":
			modifiers |= 8
		}
	}

	paramsDown := map[string]any{"type": "keyDown", "key": mainKey}
	paramsUp := map[string]any{"type": "keyUp", "key": mainKey}
	if modifiers > 0 {
		paramsDown["modifiers"] = modifiers
		paramsUp["modifiers"] = modifiers
	}
	if spec, ok := knownKeys[strings.ToLower(mainKey)]; ok {
		paramsDown["key"] = spec.key
		paramsDown["code"] = spec.code
		paramsDown["windowsVirtualKeyCode"] = spec.vk
		if spec.text != "" && modifiers == 0 {
			paramsDown["text"] = spec.text
		}
		paramsUp["key"] = spec.key
		paramsUp["code"] = spec.code
		paramsUp["windowsVirtualKeyCode"] = spec.vk
	} else if len(mainKey) == 1 {
		ch := strings.ToUpper(mainKey)[0]
		if ch >= 'A' && ch <= 'Z' {
			paramsDown["code"] = "Key" + string(ch)
			paramsDown["windowsVirtualKeyCode"] = int(ch)
			paramsUp["code"] = "Key" + string(ch)
			paramsUp["windowsVirtualKeyCode"] = int(ch)
		}
		if modifiers == 0 {
			paramsDown["text"] = mainKey
		}
	}
	if _, err := c.callCDP(ctx, wsURL, "Input.dispatchKeyEvent", paramsDown); err != nil {
		return err
	}
	_, err := c.callCDP(ctx, wsURL, "Input.dispatchKeyEvent", paramsUp)
	return err
}

func (c *CDPController) buildActStatus(
	ctx context.Context,
	active cdpTarget,
	beforeIDs map[string]struct{},
	message string,
) (BrowserActResponse, error) {
	urlOut := active.URL
	titleOut := active.Title
	raw, err := c.evalInTarget(ctx, active.WebSocketDebuggerURL, "({ url: location.href, title: document.title || '' })")
	if err == nil {
		var meta struct {
			URL   string `json:"url"`
			Title string `json:"title"`
		}
		if json.Unmarshal(raw, &meta) == nil {
			urlOut = meta.URL
			titleOut = meta.Title
		}
	}

	var newTabs []BrowserTab
	if afterPages, listErr := c.listPageTargets(ctx); listErr == nil {
		for _, p := range afterPages {
			if _, existed := beforeIDs[p.ID]; !existed {
				newTabs = append(newTabs, BrowserTab{
					TargetID: p.ID,
					Title:    p.Title,
					URL:      p.URL,
					Active:   false,
				})
			}
		}
	}
	dlg, _, dls := c.sessionDiagnostics(active.WebSocketDebuggerURL)
	return BrowserActResponse{
		OK:              true,
		URL:             urlOut,
		Title:           titleOut,
		Message:         message,
		NewTabs:         newTabs,
		LastDialog:      dlg,
		RecentDownloads: dls,
	}, nil
}
