import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import {
  clearAuthSession,
  loadStoredSession,
  registerSessionExpiredHandler,
  saveAuthSession,
  saveCachedUser,
  saveLocalDbKey,
} from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { disablePushNotifications } from '@/lib/notifications';
import { closeUserChatDB } from '@/lib/storage/chat-db';
import { clearMediaUrlCache } from '@/lib/storage/media-url-cache';
import type { User, UserSettings } from '@/lib/types/api';

interface AuthContextValue {
  ready: boolean;
  user: User | null;
  localDbKey: string | null;
  login: (identifier: string, password: string) => Promise<void>;
  register: (input: {
    email: string;
    username: string;
    displayName?: string;
    password: string;
    turnstileToken?: string;
    emailVerificationCode?: string;
  }) => Promise<void>;
  logout: () => Promise<void>;
  refreshUser: () => Promise<User | null>;
  deleteAccount: (payload: {
    password?: string;
    confirmation: 'DELETE';
  }) => Promise<void>;
  updateProfile: (payload: {
    displayName?: string;
    avatarAssetId?: string | null;
    settings?: UserSettings;
  }) => Promise<User>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [ready, setReady] = useState(false);
  const [user, setUser] = useState<User | null>(null);
  const [localDbKey, setLocalDbKey] = useState<string | null>(null);

  const applyAuthenticatedSession = useCallback(async (tokens: {
    accessToken: string;
    refreshToken: string;
    expiresAt: string;
    user: User;
    localDbKey?: string;
  }) => {
    await saveAuthSession(tokens);
    let key = tokens.localDbKey ?? null;
    if (!key) {
      const keyRes = await yukiApi.getLocalDbKey().catch(() => null);
      if (keyRes?.localDbKey) {
        key = keyRes.localDbKey;
        await saveLocalDbKey(key);
      }
    }
    setLocalDbKey(key);
    setUser(tokens.user);
  }, []);

  useEffect(() => {
    registerSessionExpiredHandler(() => {
      clearMediaUrlCache();
      // Close encrypted SQLite handle and drop key from memory/SecureStore while
      // retaining the encrypted .db file on disk for next authenticated login.
      void closeUserChatDB();
      setLocalDbKey(null);
      setUser(null);
    });
    return () => registerSessionExpiredHandler(null);
  }, []);

  useEffect(() => {
    let active = true;
    loadStoredSession()
      .then(async (stored) => {
        if (!active) return;
        if (!stored.accessToken && !stored.refreshToken) {
          setLocalDbKey(null);
          setUser(null);
          return;
        }
        if (stored.localDbKey) {
          setLocalDbKey(stored.localDbKey);
        }
        if (stored.user) {
          setUser(stored.user);
        }
        try {
          const fresh = await yukiApi.getMe();
          if (active) {
            setUser(fresh);
            await saveCachedUser(fresh);
          }
          if (!stored.localDbKey && active) {
            const keyRes = await yukiApi.getLocalDbKey().catch(() => null);
            if (active && keyRes?.localDbKey) {
              await saveLocalDbKey(keyRes.localDbKey);
              setLocalDbKey(keyRes.localDbKey);
            }
          }
        } catch {
          // 离线启动时保留缓存用户与已存本地密钥；若是 401 已由拦截器清空会话
        }
      })
      .finally(() => {
        if (active) setReady(true);
      });
    return () => {
      active = false;
    };
  }, []);

  const login = useCallback(
    async (identifier: string, password: string): Promise<void> => {
      const tokens = await yukiApi.login(identifier, password);
      await applyAuthenticatedSession(tokens);
    },
    [applyAuthenticatedSession],
  );

  const register = useCallback(
    async (input: {
      email: string;
      username: string;
      displayName?: string;
      password: string;
      turnstileToken?: string;
      emailVerificationCode?: string;
    }) => {
      const tokens = await yukiApi.register(input);
      await applyAuthenticatedSession(tokens);
    },
    [applyAuthenticatedSession],
  );

  const logout = useCallback(async () => {
    await disablePushNotifications().catch(() => undefined);
    await yukiApi.logout().catch(() => undefined);
    await closeUserChatDB();
    await clearAuthSession();
    clearMediaUrlCache();
    setLocalDbKey(null);
    setUser(null);
  }, []);

  const refreshUser = useCallback(async () => {
    try {
      const fresh = await yukiApi.getMe();
      setUser(fresh);
      await saveCachedUser(fresh);
      return fresh;
    } catch {
      return null;
    }
  }, []);

  const deleteAccount = useCallback(
    async (payload: { password?: string; confirmation: 'DELETE' }) => {
      await disablePushNotifications().catch(() => undefined);
      await yukiApi.deleteAccount(payload);
      await closeUserChatDB();
      await clearAuthSession();
      clearMediaUrlCache();
      setLocalDbKey(null);
      setUser(null);
    },
    [],
  );

  const updateProfile = useCallback(
    async (payload: {
      displayName?: string;
      avatarAssetId?: string | null;
      settings?: UserSettings;
    }) => {
      const updated = await yukiApi.updateMe(payload);
      setUser(updated);
      await saveCachedUser(updated);
      return updated;
    },
    [],
  );

  const value = useMemo<AuthContextValue>(
    () => ({
      ready,
      user,
      localDbKey,
      login,
      register,
      logout,
      refreshUser,
      deleteAccount,
      updateProfile,
    }),
    [ready, user, localDbKey, login, register, logout, refreshUser, deleteAccount, updateProfile],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider');
  return ctx;
}
