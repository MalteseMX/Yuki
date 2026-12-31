import { useEffect, useRef, useState } from 'react';
import { useSearchParams } from 'react-router';
import { yukiApi } from '@/adapters/api.ts';

declare global {
  interface Window {
    turnstile?: {
      render: (
        container: HTMLElement,
        options: {
          sitekey: string;
          action?: string;
          theme?: 'light' | 'dark' | 'auto';
          callback?: (token: string) => void;
          'expired-callback'?: () => void;
          'error-callback'?: (code?: string) => void;
        },
      ) => string;
      reset: (widgetId?: string) => void;
      remove: (widgetId?: string) => void;
    };
    ReactNativeWebView?: {
      postMessage: (data: string) => void;
    };
  }
}

const TURNSTILE_SCRIPT_SRC =
  'https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit';

function postBridgeEvent(payload: {
  type: 'yuki-turnstile';
  event: 'token' | 'expired' | 'error';
  token?: string;
  error?: string;
}) {
  const serialized = JSON.stringify(payload);
  try {
    window.ReactNativeWebView?.postMessage(serialized);
  } catch {
    // ignore
  }
  try {
    if (window.parent && window.parent !== window) {
      window.parent.postMessage(payload, '*');
    }
  } catch {
    // ignore
  }
}

function loadTurnstileScript(): Promise<void> {
  if (window.turnstile) {
    return Promise.resolve();
  }
  return new Promise((resolve, reject) => {
    const existing = document.querySelector<HTMLScriptElement>(
      `script[src="${TURNSTILE_SCRIPT_SRC}"]`,
    );
    if (existing) {
      existing.addEventListener('load', () => resolve(), { once: true });
      existing.addEventListener('error', () => reject(new Error('Failed to load Turnstile')), {
        once: true,
      });
      return;
    }
    const script = document.createElement('script');
    script.src = TURNSTILE_SCRIPT_SRC;
    script.async = true;
    script.defer = true;
    script.onload = () => resolve();
    script.onerror = () => reject(new Error('Failed to load Turnstile'));
    document.head.appendChild(script);
  });
}

/**
 * Lightweight hosted Cloudflare Turnstile challenge page used by Tauri Desktop iframes and
 * React Native system WebViews so all platforms verify under the same allowed domain.
 */
export function TurnstileChallengePage() {
  const [params] = useSearchParams();
  const containerRef = useRef<HTMLDivElement | null>(null);
  const widgetIdRef = useRef<string | null>(null);

  const querySiteKey = (params.get('siteKey') || '').trim();
  const action = (params.get('action') || 'register').trim();
  const themeParam = params.get('theme');
  const theme: 'light' | 'dark' | 'auto' =
    themeParam === 'dark' ? 'dark' : themeParam === 'light' ? 'light' : 'auto';

  const [resolvedSiteKey, setResolvedSiteKey] = useState(querySiteKey);
  const [errorMsg, setErrorMsg] = useState('');

  useEffect(() => {
    if (querySiteKey) {
      return;
    }
    let active = true;
    void yukiApi
      .getAuthConfig()
      .then((cfg) => {
        if (!active) return;
        if (cfg.turnstileEnabled && cfg.turnstileSiteKey) {
          setResolvedSiteKey(cfg.turnstileSiteKey);
        } else {
          setErrorMsg('Turnstile 未启用');
        }
      })
      .catch(() => {
        if (active) setErrorMsg('无法加载人机验证配置');
      });
    return () => {
      active = false;
    };
  }, [querySiteKey]);

  useEffect(() => {
    if (!resolvedSiteKey || !containerRef.current) {
      return;
    }
    let cancelled = false;
    void loadTurnstileScript()
      .then(() => {
        if (cancelled || !containerRef.current || !window.turnstile) return;
        containerRef.current.innerHTML = '';
        widgetIdRef.current = window.turnstile.render(containerRef.current, {
          sitekey: resolvedSiteKey,
          action,
          theme,
          callback: (token) => {
            postBridgeEvent({ type: 'yuki-turnstile', event: 'token', token });
          },
          'expired-callback': () => {
            postBridgeEvent({ type: 'yuki-turnstile', event: 'expired' });
          },
          'error-callback': (code) => {
            postBridgeEvent({
              type: 'yuki-turnstile',
              event: 'error',
              error: code || 'turnstile_error',
            });
          },
        });
      })
      .catch((err) => {
        if (cancelled) return;
        const msg = err instanceof Error ? err.message : '验证组件加载失败';
        setErrorMsg(msg);
        postBridgeEvent({ type: 'yuki-turnstile', event: 'error', error: msg });
      });

    return () => {
      cancelled = true;
      if (widgetIdRef.current && window.turnstile) {
        try {
          window.turnstile.remove(widgetIdRef.current);
        } catch {
          // ignore
        }
        widgetIdRef.current = null;
      }
    };
  }, [resolvedSiteKey, action, theme]);

  return (
    <div
      style={{
        minHeight: '100vh',
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        background: 'transparent',
        margin: 0,
        padding: 4,
      }}
    >
      {errorMsg ? (
        <p style={{ fontSize: 12, color: '#c7231a', margin: 0 }}>{errorMsg}</p>
      ) : (
        <div ref={containerRef} />
      )}
    </div>
  );
}
