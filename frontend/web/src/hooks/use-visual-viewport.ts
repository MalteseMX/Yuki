import { useEffect } from 'react';

const KEYBOARD_SHRINK_THRESHOLD_PX = 140;

function isEditableFocused(): boolean {
  if (typeof document === 'undefined') return false;
  const el = document.activeElement;
  if (!el) return false;
  const tag = el.tagName;
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return true;
  return el instanceof HTMLElement && el.isContentEditable;
}

/**
 * Keeps the Web viewport height and virtual-keyboard inset synced across both
 * `interactive-widget=resizes-content` (Android Chrome) and `resizes-visual`
 * (iOS Safari / older mobile browsers), so the chat top bar never gets pushed
 * off-screen and the composer sits flush above the virtual keyboard.
 */
export function useVisualViewportSync() {
  useEffect(() => {
    if (typeof window === 'undefined') return;
    const root = document.documentElement;
    const vv = window.visualViewport;
    if (!vv) return;

    let lastWidth = Math.round(vv.width);
    let baselineHeight = Math.max(window.innerHeight, Math.round(vv.height));
    let rafId = 0;

    const apply = () => {
      rafId = 0;
      const curWidth = Math.round(vv.width);
      const curHeight = Math.round(vv.height);
      const curTop = Math.max(0, Math.round(vv.offsetTop));

      // Reset orientation/resize baseline when viewport width changes or expands
      if (Math.abs(curWidth - lastWidth) > 32) {
        lastWidth = curWidth;
        baselineHeight = Math.max(window.innerHeight, curHeight);
      } else if (curHeight > baselineHeight) {
        baselineHeight = curHeight;
      }

      const shrunkBy = baselineHeight - curHeight;
      const isCompact = curWidth < 720;
      const keyboardOpen =
        isCompact && shrunkBy > KEYBOARD_SHRINK_THRESHOLD_PX && isEditableFocused();

      root.style.setProperty('--app-vh', `${curHeight}px`);
      root.style.setProperty('--app-vtop', `${curTop}px`);
      if (keyboardOpen) {
        root.setAttribute('data-keyboard-open', 'true');
      } else {
        root.removeAttribute('data-keyboard-open');
      }
    };

    const schedule = () => {
      if (rafId) return;
      rafId = window.requestAnimationFrame(apply);
    };

    apply();
    vv.addEventListener('resize', schedule);
    vv.addEventListener('scroll', schedule);
    window.addEventListener('focusin', schedule);
    window.addEventListener('focusout', schedule);

    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      vv.removeEventListener('resize', schedule);
      vv.removeEventListener('scroll', schedule);
      window.removeEventListener('focusin', schedule);
      window.removeEventListener('focusout', schedule);
      root.style.removeProperty('--app-vh');
      root.style.removeProperty('--app-vtop');
      root.removeAttribute('data-keyboard-open');
    };
  }, []);
}
