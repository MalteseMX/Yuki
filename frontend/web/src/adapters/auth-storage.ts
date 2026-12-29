import type { AuthStorageAdapter, AuthTokens, StoredAuthSession, User } from '@yuki/core';

const KEY_REFRESH = 'yuki_web_refresh_token';
const KEY_USER = 'yuki_web_user_profile';
const KEY_DEVICE = 'yuki_web_device_id';
const KEY_PERSIST = 'yuki_web_keep_signed_in';

function safeStorage(kind: 'local' | 'session'): Storage | null {
  try {
    return kind === 'local' ? window.localStorage : window.sessionStorage;
  } catch {
    return null;
  }
}

export function getKeepSignedInPreference(): boolean {
  const local = safeStorage('local');
  const raw = local?.getItem(KEY_PERSIST);
  return raw !== '0';
}

export function setKeepSignedInPreference(keep: boolean): void {
  safeStorage('local')?.setItem(KEY_PERSIST, keep ? '1' : '0');
}

function activeStore(): Storage | null {
  return getKeepSignedInPreference() ? safeStorage('local') : safeStorage('session');
}

const SECURE_KEY_REFRESH = 'refresh_token';

function generateDeviceId(): string {
  const prefix = typeof window !== 'undefined' && window.yukiDesktop ? 'desktop' : 'web';
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

async function readSecureRefreshToken(): Promise<string | null> {
  const bridge = typeof window !== 'undefined' ? window.yukiDesktop?.secureStore : undefined;
  if (bridge) {
    try {
      const secureVal = await bridge.get(SECURE_KEY_REFRESH);
      if (secureVal) return secureVal;
    } catch {
      // fall through to web storage fallback
    }
  }
  return (
    safeStorage('local')?.getItem(KEY_REFRESH) ??
    safeStorage('session')?.getItem(KEY_REFRESH) ??
    null
  );
}

export const webAuthStorage: AuthStorageAdapter = {
  async loadSession(): Promise<StoredAuthSession> {
    const local = safeStorage('local');
    const session = safeStorage('session');
    const refreshToken = await readSecureRefreshToken();
    const rawUser = local?.getItem(KEY_USER) ?? session?.getItem(KEY_USER) ?? null;
    let user: User | null = null;
    if (rawUser) {
      try {
        user = JSON.parse(rawUser) as User;
      } catch {
        user = null;
      }
    }
    return {
      accessToken: null,
      refreshToken,
      localDbKey: null,
      user,
    };
  },

  async saveSession(tokens: AuthTokens): Promise<void> {
    const local = safeStorage('local');
    const session = safeStorage('session');
    local?.removeItem(KEY_REFRESH);
    local?.removeItem(KEY_USER);
    session?.removeItem(KEY_REFRESH);
    session?.removeItem(KEY_USER);

    const bridge = typeof window !== 'undefined' ? window.yukiDesktop?.secureStore : undefined;
    const store = activeStore();
    if (tokens.refreshToken) {
      if (bridge && getKeepSignedInPreference()) {
        await bridge.set(SECURE_KEY_REFRESH, tokens.refreshToken);
      } else {
        store?.setItem(KEY_REFRESH, tokens.refreshToken);
      }
    }
    if (tokens.user) {
      store?.setItem(KEY_USER, JSON.stringify(tokens.user));
    }
  },

  async saveCachedUser(user: User): Promise<void> {
    const store = activeStore();
    store?.setItem(KEY_USER, JSON.stringify(user));
  },

  async getRefreshToken(): Promise<string | null> {
    return readSecureRefreshToken();
  },

  async clearSession(): Promise<void> {
    const bridge = typeof window !== 'undefined' ? window.yukiDesktop?.secureStore : undefined;
    if (bridge) {
      try {
        await bridge.delete(SECURE_KEY_REFRESH);
      } catch {
        // ignore
      }
    }
    safeStorage('local')?.removeItem(KEY_REFRESH);
    safeStorage('local')?.removeItem(KEY_USER);
    safeStorage('session')?.removeItem(KEY_REFRESH);
    safeStorage('session')?.removeItem(KEY_USER);
  },

  async getOrCreateDeviceId(): Promise<string> {
    const local = safeStorage('local');
    const existing = local?.getItem(KEY_DEVICE);
    if (existing) return existing;
    const created = generateDeviceId();
    local?.setItem(KEY_DEVICE, created);
    return created;
  },
};
