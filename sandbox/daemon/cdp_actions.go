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
