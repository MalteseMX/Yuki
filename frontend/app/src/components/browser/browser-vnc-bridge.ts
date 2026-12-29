import type { KeyEventStep } from '@/components/browser/keysym';
import { hapticLongPress, hapticTap } from '@/lib/haptics';
import type { YukiVncViewRef } from '@/lib/vnc';

export type PointerMode = 'touchpad' | 'direct';

/**
 * Imperative VNC pointer/keyboard bridge held outside React render state so
 * 120fps gesture callbacks can dispatch RFB commands without React re-renders.
 */
export class BrowserVncBridge {
  private view: YukiVncViewRef | null = null;
  fbWidth = 1440;
  fbHeight = 900;
  baseW = 1440;
  baseH = 900;
  offsetX = 0;
  offsetY = 0;
  winWidth = 1440;
  winHeight = 900;
  cursorX = 720;
  cursorY = 450;
  pointerMode: PointerMode = 'touchpad';
  dragHeld = false;

  attach(view: YukiVncViewRef | null) {
    this.view = view;
  }

  updateMetrics(metrics: {
    fbWidth: number;
    fbHeight: number;
    baseW: number;
    baseH: number;
    offsetX: number;
    offsetY: number;
    winWidth: number;
    winHeight: number;
    pointerMode: PointerMode;
  }) {
    this.fbWidth = metrics.fbWidth;
    this.fbHeight = metrics.fbHeight;
    this.baseW = metrics.baseW;
    this.baseH = metrics.baseH;
    this.offsetX = metrics.offsetX;
    this.offsetY = metrics.offsetY;
    this.winWidth = metrics.winWidth;
    this.winHeight = metrics.winHeight;
    this.pointerMode = metrics.pointerMode;
  }

  setCursor(x: number, y: number) {
    this.cursorX = x;
    this.cursorY = y;
  }

  sendKeySteps(steps: KeyEventStep[]) {
    const vnc = this.view;
    if (!vnc) return;
    void (async () => {
      for (const step of steps) {
        await vnc.sendKeyEvent(step.keysym, step.down);
      }
    })();
  }

  requestDesktopSize(w: number, h: number) {
    void this.view?.requestDesktopSize(w, h);
  }

  disconnect(): Promise<void> {
    return this.view?.disconnect().catch(() => undefined) ?? Promise.resolve();
  }

  screenToFb(sx: number, sy: number, curScale: number, curTx: number, curTy: number) {
    const centerX = this.winWidth / 2;
    const centerY = this.winHeight / 2;
    const unscaledX = (sx - centerX - curTx) / Math.max(0.1, curScale) + centerX;
    const unscaledY = (sy - centerY - curTy) / Math.max(0.1, curScale) + centerY;
    const relX = (unscaledX - this.offsetX) / Math.max(1, this.baseW);
    const relY = (unscaledY - this.offsetY) / Math.max(1, this.baseH);
    return {
      x: Math.max(0, Math.min(this.fbWidth - 1, Math.round(relX * this.fbWidth))),
      y: Math.max(0, Math.min(this.fbHeight - 1, Math.round(relY * this.fbHeight))),
    };
  }

  clickAt(x: number, y: number, buttonMask: number) {
    this.cursorX = x;
    this.cursorY = y;
    const vnc = this.view;
    if (!vnc) return;
    void vnc.sendPointerEvent(x, y, buttonMask).then(() => vnc.sendPointerEvent(x, y, 0));
  }

  handleSingleTap(sx: number, sy: number, curScale: number, curTx: number, curTy: number) {
    hapticTap();
    if (this.pointerMode === 'touchpad') {
      this.clickAt(this.cursorX, this.cursorY, 1);
    } else {
      const pt = this.screenToFb(sx, sy, curScale, curTx, curTy);
      this.clickAt(pt.x, pt.y, 1);
    }
  }

  handleRightClick(sx: number, sy: number, curScale: number, curTx: number, curTy: number) {
    hapticLongPress();
    if (this.pointerMode === 'touchpad') {
      this.clickAt(this.cursorX, this.cursorY, 4);
    } else {
      const pt = this.screenToFb(sx, sy, curScale, curTx, curTy);
      this.clickAt(pt.x, pt.y, 4);
    }
  }

  sendPointer(x: number, y: number, buttonMask: number) {
    this.cursorX = Math.max(0, Math.min(this.fbWidth - 1, Math.round(x)));
    this.cursorY = Math.max(0, Math.min(this.fbHeight - 1, Math.round(y)));
    this.dragHeld = buttonMask === 1;
    void this.view?.sendPointerEvent(this.cursorX, this.cursorY, buttonMask);
  }

  directMove(sx: number, sy: number, curScale: number, curTx: number, curTy: number, mask: number) {
    const pt = this.screenToFb(sx, sy, curScale, curTx, curTy);
    this.sendPointer(pt.x, pt.y, mask);
  }

  wheelScroll(direction: 'up' | 'down') {
    const mask = direction === 'up' ? 8 : 16;
    const x = this.cursorX;
    const y = this.cursorY;
    void this.view
      ?.sendPointerEvent(x, y, mask)
      .then(() => this.view?.sendPointerEvent(x, y, 0));
  }

  releaseDragIfNeeded() {
    if (this.dragHeld) {
      this.dragHeld = false;
      void this.view?.sendPointerEvent(this.cursorX, this.cursorY, 0);
    }
  }
}

export function formatCountdown(seconds: number): string {
  const safe = Math.max(0, Math.floor(seconds));
  const mins = Math.floor(safe / 60);
  const secs = safe % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}
