import { DEFAULT_API_BASE_URL } from '@yuki/core';
import { useEffect, useRef } from 'react';

function isDesktopTauriRuntime(): boolean {
  if (typeof window === 'undefined') return false;
  return (
    '__TAURI_INTERNALS__' in window ||
    window.location?.protocol === 'tauri:' ||
    window.location?.hostname === 'tauri.localhost'
  );
}

const TURNSTILE_SCRIPT_SRC =
  'https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit';

interface TurnstileWidgetProps {
  siteKey: string;
  action?: string;
  theme: 'light' | 'dark';
  resetKey: number;
  onToken: (token: string) => void;
  onExpire?: () => void;
  onError?: (message: string) => void;
}

function loadScript(): Promise<void> {
  if (window.turnstile) {
    return Promise.resolve();
  }
  return new Promise((resolve, reject) => {
    const existing = document.querySelector<HTMLScriptElement>(
      `script[src="${TURNSTILE_SCRIPT_SRC}"]`,
    );
    if (existing) {
      existing.addEventListener('load', () => resolve(), { once: true });
      existing.addEventListener('error', () => reject(new Error('无法加载 Cloudflare 验证组件')), {
        once: true,
      });
      return;
    }
    const script = document.createElement('script');
    script.src = TURNSTILE_SCRIPT_SRC;
    script.async = true;
    script.defer = true;
    script.onload = () => resolve();
    script.onerror = () => reject(new Error('无法加载 Cloudflare 验证组件'));
    document.head.appendChild(script);
  });
}

/**
 * Renders Cloudflare Turnstile natively on Web, or embeds the hosted challenge page via iframe
 * on Tauri Desktop so Cloudflare hostname verification always matches `yuki.maltese.app`.
 */
export function TurnstileWidget({
  siteKey,
  action = 'register',
  theme,
  resetKey,
  onToken,
  onExpire,
  onError,
}: TurnstileWidgetProps) {
  const isDesktop = isDesktopTauriRuntime();
  const containerRef = useRef<HTMLDivElement | null>(null);
  const widgetIdRef = useRef<string | null>(null);
  const onTokenRef = useRef(onToken);
  const onExpireRef = useRef(onExpire);
  const onErrorRef = useRef(onError);

  useEffect(() => {
    onTokenRef.current = onToken;
    onExpireRef.current = onExpire;
    onErrorRef.current = onError;
  }, [onToken, onExpire, onError]);

  // Desktop iframe postMessage listener
  useEffect(() => {
    if (!isDesktop || !siteKey) {
      return;
    }
    const expectedOrigin = new URL(DEFAULT_API_BASE_URL).origin;
    const handleMessage = (event: MessageEvent) => {
      if (event.origin !== expectedOrigin) {
        return;
      }
      const data = event.data as
        | { type?: string; event?: string; token?: string; error?: string }
        | undefined;
      if (!data || data.type !== 'yuki-turnstile') {
        return;
      }
      if (data.event === 'token' && data.token) {
        onTokenRef.current(data.token);
      } else if (data.event === 'expired') {
        onTokenRef.current('');
        onExpireRef.current?.();
      } else if (data.event === 'error') {
        onTokenRef.current('');
        onErrorRef.current?.(data.error || '人机验证失败，请重试');
      }
    };
    window.addEventListener('message', handleMessage);
    return () => window.removeEventListener('message', handleMessage);
  }, [isDesktop, siteKey]);

  // Web native Turnstile rendering
  useEffect(() => {
    if (isDesktop || !siteKey || !containerRef.current) {
      return;
    }
    let cancelled = false;
    void loadScript()
      .then(() => {
        if (cancelled || !containerRef.current || !window.turnstile) return;
        containerRef.current.innerHTML = '';
        widgetIdRef.current = window.turnstile.render(containerRef.current, {
          sitekey: siteKey,
          action,
          theme,
          callback: (token) => onTokenRef.current(token),
          'expired-callback': () => {
            onTokenRef.current('');
            onExpireRef.current?.();
          },
          'error-callback': (code) => {
            onTokenRef.current('');
            onErrorRef.current?.(code || '人机验证失败，请重试');
          },
        });
      })
      .catch((err) => {
        if (!cancelled) {
          onErrorRef.current?.(err instanceof Error ? err.message : '人机验证组件加载失败');
        }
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
  }, [isDesktop, siteKey, action, theme, resetKey]);

  if (!siteKey) {
    return null;
  }

  if (isDesktop) {
    const src = `${DEFAULT_API_BASE_URL}/auth/challenge?embed=1&siteKey=${encodeURIComponent(
      siteKey,
    )}&action=${encodeURIComponent(action)}&theme=${encodeURIComponent(theme)}&r=${resetKey}`;
    return (
      <div className="flex justify-center overflow-hidden rounded-[12px]">
        <iframe
          key={resetKey}
          src={src}
          title="Cloudflare Turnstile"
          className="h-[74px] w-full max-w-[320px] border-0 bg-transparent"
          sandbox="allow-scripts allow-same-origin allow-forms"
        />
      </div>
    );
  }

  return (
    <div className="flex min-h-[68px] items-center justify-center">
      <div ref={containerRef} />
    </div>
  );
}
