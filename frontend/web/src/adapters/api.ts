import {
  createYukiApi,
  DEFAULT_API_BASE_URL,
  normalizeApiBaseUrl,
  testApiConnection as coreTestApiConnection,
  YukiHttpClient,
  type DeviceInfoProvider,
} from '@yuki/core';
import { webAuthStorage } from './auth-storage.ts';

function desktopAwareFetch(input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
  const impl = typeof window !== 'undefined' ? window.yukiDesktop?.fetch : undefined;
  return impl ? impl(input, init) : globalThis.fetch(input, init);
}

const KEY_API_BASE_URL = 'yuki_client_api_base_url';

function readStoredCustomUrl(): string | null {
  try {
    const raw = window.localStorage.getItem(KEY_API_BASE_URL)?.trim();
    if (!raw) return null;
    const normalized = normalizeApiBaseUrl(raw);
    return normalized.ok ? normalized.url : null;
  } catch {
    return null;
  }
}

let customApiBaseUrlMem: string | null =
  typeof window !== 'undefined' ? readStoredCustomUrl() : null;

const apiBaseUrlListeners = new Set<(url: string) => void>();

function notifyApiBaseUrlListeners(): void {
  const current = getDisplayApiBaseUrl();
  void window.yukiDesktop?.setApiOrigin(current);
  for (const listener of apiBaseUrlListeners) {
    listener(current);
  }
}

function isBrowserHttpOrigin(): boolean {
  if (typeof window === 'undefined') return false;
  if ('__TAURI_INTERNALS__' in window) return false;
  const proto = window.location?.protocol;
  const host = window.location?.hostname;
  return (proto === 'http:' || proto === 'https:') && host !== 'tauri.localhost';
}

export function getDefaultApiBaseUrl(): string {
  const configured = (import.meta.env.VITE_API_BASE_URL as string | undefined)?.trim();
  if (configured === 'same-origin') return '';
  if (configured) {
    const normalized = normalizeApiBaseUrl(configured);
    return normalized.ok ? normalized.url : configured.replace(/\/+$/, '');
  }
  if (isBrowserHttpOrigin()) {
    return '';
  }
  return DEFAULT_API_BASE_URL;
}

export function getDefaultDisplayApiBaseUrl(): string {
  const def = getDefaultApiBaseUrl();
  if (def) return def;
  if (isBrowserHttpOrigin() && window.location?.origin) {
    return window.location.origin;
  }
  return DEFAULT_API_BASE_URL;
}

export function getStoredCustomApiBaseUrl(): string | null {
  return customApiBaseUrlMem;
}

/** Returns '' when using same-origin proxy (Vite/Nginx), or full custom URL when overridden. */
export function getApiBaseUrl(): string {
  return customApiBaseUrlMem ?? getDefaultApiBaseUrl();
}

/** Returns a concrete URL suitable for display, webhook URLs, and server-config input. */
export function getDisplayApiBaseUrl(): string {
  return customApiBaseUrlMem ?? getDefaultDisplayApiBaseUrl();
}

export function subscribeApiBaseUrl(cb: (url: string) => void): () => void {
  apiBaseUrlListeners.add(cb);
  return () => {
    apiBaseUrlListeners.delete(cb);
  };
}

export function saveCustomApiBaseUrl(raw: string | null): string {
  const defaultDisplay = getDefaultDisplayApiBaseUrl();
  if (raw === null || !raw.trim()) {
    customApiBaseUrlMem = null;
    try {
      window.localStorage.removeItem(KEY_API_BASE_URL);
    } catch {
      // ignore
    }
    notifyApiBaseUrlListeners();
    return getDisplayApiBaseUrl();
  }

  const normalized = normalizeApiBaseUrl(raw);
  if (!normalized.ok) {
    throw new Error(normalized.error);
  }

  if (normalized.url === defaultDisplay || normalized.url === getDefaultApiBaseUrl()) {
    customApiBaseUrlMem = null;
    try {
      window.localStorage.removeItem(KEY_API_BASE_URL);
    } catch {
      // ignore
    }
  } else {
    customApiBaseUrlMem = normalized.url;
    try {
      window.localStorage.setItem(KEY_API_BASE_URL, normalized.url);
    } catch {
      // ignore
    }
  }
  notifyApiBaseUrlListeners();
  return getDisplayApiBaseUrl();
}

export { normalizeApiBaseUrl };

export function testApiConnection(rawUrl: string) {
  return coreTestApiConnection(rawUrl, desktopAwareFetch);
}

/**
 * Rewrites backend-issued loopback gateway URLs (ws://127.0.0.1:8085/ws/...)
 * to the browser's current origin so LAN devices reach browser-gateway cleanly
 * through Vite/Nginx proxy (or the custom API host if configured).
 */
export function resolveGatewayWsUrl(rawUrl: string): string {
  if (typeof window === 'undefined' || !rawUrl) return rawUrl;
  try {
    const parsed = new URL(rawUrl);
    const isLoopback =
      parsed.hostname === '127.0.0.1' ||
      parsed.hostname === 'localhost' ||
      parsed.hostname === '::1';
    if (!isLoopback) return rawUrl;

    const apiBase = getApiBaseUrl();
    if (apiBase) {
      const apiParsed = new URL(apiBase);
      const apiIsLoopback =
        apiParsed.hostname === '127.0.0.1' ||
        apiParsed.hostname === 'localhost' ||
        apiParsed.hostname === '::1';
      if (!apiIsLoopback) {
        const wsProto = apiParsed.protocol === 'https:' ? 'wss:' : 'ws:';
        return `${wsProto}//${apiParsed.host}${parsed.pathname}${parsed.search}`;
      }
      return rawUrl;
    }

    if (
      (window.location.protocol === 'http:' || window.location.protocol === 'https:') &&
      window.location.hostname !== 'tauri.localhost'
    ) {
      const wsProto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
      return `${wsProto}//${window.location.host}${parsed.pathname}${parsed.search}`;
    }
    return rawUrl;
  } catch {
    return rawUrl;
  }
}

function resolveBrowserDeviceName(): string {
  if (typeof window !== 'undefined' && window.yukiDesktop) {
    const p = window.yukiDesktop.platform;
    if (p === 'darwin') return 'Yuki Desktop (macOS)';
    if (p === 'win32') return 'Yuki Desktop (Windows)';
    if (p === 'linux') return 'Yuki Desktop (Linux)';
    return 'Yuki Desktop';
  }
  if (typeof navigator === 'undefined') return 'Yuki Web';
  const ua = navigator.userAgent;
  if (ua.includes('Edg/')) return 'Yuki Web (Edge)';
  if (ua.includes('Chrome/')) return 'Yuki Web (Chrome)';
  if (ua.includes('Firefox/')) return 'Yuki Web (Firefox)';
  if (ua.includes('Safari/')) return 'Yuki Web (Safari)';
  return 'Yuki Web';
}

if (typeof window !== 'undefined' && window.yukiDesktop) {
  void window.yukiDesktop.setApiOrigin(getDisplayApiBaseUrl());
}

const webDeviceInfo: DeviceInfoProvider = {
  getDeviceName: resolveBrowserDeviceName,
  getPlatform: () => 'web',
};

export const httpClient = new YukiHttpClient({
  getApiBaseUrl,
  storage: webAuthStorage,
  fetchImpl: desktopAwareFetch,
});

export const yukiApi = createYukiApi(httpClient, webDeviceInfo);

/* ---------- Signed Media URL Cache ---------- */

interface CachedMediaUrl {
  url: string;
  thumb: string;
  expiresAtMs: number;
}

const MEDIA_URL_TTL_MS = 10 * 60 * 1000;
const MIN_MEDIA_URL_TTL_MS = 30 * 1000;
const mediaUrlCache = new Map<string, CachedMediaUrl>();
const mediaUrlInflight = new Map<string, Promise<CachedMediaUrl>>();

export function clearSignedMediaCache(): void {
  mediaUrlCache.clear();
  mediaUrlInflight.clear();
}

export function invalidateSignedMediaUrl(assetId: string): void {
  mediaUrlCache.delete(assetId);
}

export function getCachedSignedMediaUrl(assetId: string): CachedMediaUrl | null {
  const entry = mediaUrlCache.get(assetId);
  if (!entry) return null;
  if (entry.expiresAtMs <= Date.now()) {
    mediaUrlCache.delete(assetId);
    return null;
  }
  return entry;
}

export async function fetchSignedMediaUrl(
  assetId: string,
  forceRefresh = false,
): Promise<CachedMediaUrl> {
  if (!forceRefresh) {
    const cached = getCachedSignedMediaUrl(assetId);
    if (cached) return cached;
  } else {
    mediaUrlCache.delete(assetId);
  }

  const inflight = mediaUrlInflight.get(assetId);
  if (inflight && !forceRefresh) return inflight;

  const task = yukiApi
    .getMediaUrl(assetId)
    .then((res) => {
      const now = Date.now();
      const parsedExp = res.expiresAt ? Date.parse(res.expiresAt) : Number.NaN;
      const serverSafeExp = Number.isFinite(parsedExp) ? parsedExp - 60_000 : now + MEDIA_URL_TTL_MS;
      const expiresAtMs = Math.max(
        now + MIN_MEDIA_URL_TTL_MS,
        Math.min(now + MEDIA_URL_TTL_MS, serverSafeExp),
      );
      const entry: CachedMediaUrl = {
        url: res.url,
        thumb: res.thumbnailUrl || res.url,
        expiresAtMs,
      };
      mediaUrlCache.set(assetId, entry);
      return entry;
    })
    .finally(() => {
      mediaUrlInflight.delete(assetId);
    });

  mediaUrlInflight.set(assetId, task);
  return task;
}
