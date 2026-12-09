import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { clearMediaUrlCache } from '@/components/chat/message-bubble';
import { clearAvatarUrlCache } from '@/components/ui/avatar-badge';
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
import type { User, UserSettings } from '@/lib/types/api';

export interface LoginResult {
  mfaRequired?: boolean;
  mfaToken?: string;
}

interface AuthContextValue {
  ready: boolean;
  user: User | null;
  localDbKey: string | null;
  login: (identifier: string, password: string) => Promise<LoginResult>;
  completeMfaLogin: (mfaToken: string, code: string) => Promise<void>;
  completeOAuthExchange: (code: string) => Promise<LoginResult>;
  register: (input: {
    email: string;
    username: string;
    display_name?: string;
    password: string;
  }) => Promise<void>;
  logout: () => Promise<void>;
  refreshUser: () => Promise<User | null>;
  deleteAccount: (payload: {
    password?: string;
    totp_code?: string;
    confirmation: 'DELETE';
  }) => Promise<void>;
  updateProfile: (payload: {
    display_name?: string;
    avatar_asset_id?: string | null;
    settings?: UserSettings;
  }) => Promise<User>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [ready, setReady] = useState(false);
  const [user, setUser] = useState<User | null>(null);
  const [localDbKey, setLocalDbKey] = useState<string | null>(null);
  const userIdRef = useRef<string | null>(null);

  useEffect(() => {
    userIdRef.current = user?.id ?? null;
  }, [user?.id]);

  const applyAuthenticatedSession = useCallback(async (tokens: {
    access_token: string;
    refresh_token: string;
    expires_at: string;
    user: User;
    local_db_key?: string;
  }) => {
    await saveAuthSession(tokens);
    let key = tokens.local_db_key ?? null;
    if (!key) {
      const keyRes = await yukiApi.getLocalDbKey().catch(() => null);
      if (keyRes?.local_db_key) {
        key = keyRes.local_db_key;
        await saveLocalDbKey(key);
      }
    }
    setLocalDbKey(key);
    setUser(tokens.user);
  }, []);

  useEffect(() => {
    registerSessionExpiredHandler(() => {
      clearMediaUrlCache();
      clearAvatarUrlCache();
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
            if (active && keyRes?.local_db_key) {
              await saveLocalDbKey(keyRes.local_db_key);
              setLocalDbKey(keyRes.local_db_key);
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
    async (identifier: string, password: string): Promise<LoginResult> => {
      const tokens = await yukiApi.login(identifier, password);
      if (tokens.mfa_required && tokens.mfa_token) {
        return { mfaRequired: true, mfaToken: tokens.mfa_token };
      }
      await applyAuthenticatedSession(tokens);
      return {};
    },
    [applyAuthenticatedSession],
  );

  const completeMfaLogin = useCallback(
    async (mfaToken: string, code: string) => {
      const tokens = await yukiApi.verifyMfa(mfaToken, code);
      await applyAuthenticatedSession(tokens);
    },
    [applyAuthenticatedSession],
  );

  const completeOAuthExchange = useCallback(
    async (code: string): Promise<LoginResult> => {
      const tokens = await yukiApi.exchangeOAuthCode(code);
      if (tokens.mfa_required && tokens.mfa_token) {
        return { mfaRequired: true, mfaToken: tokens.mfa_token };
      }
      await applyAuthenticatedSession(tokens);
      return {};
    },
    [applyAuthenticatedSession],
  );

  const register = useCallback(
    async (input: {
      email: string;
      username: string;
      display_name?: string;
      password: string;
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
    clearAvatarUrlCache();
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
    async (payload: { password?: string; totp_code?: string; confirmation: 'DELETE' }) => {
      await disablePushNotifications().catch(() => undefined);
      await yukiApi.deleteAccount(payload);
      await closeUserChatDB();
      await clearAuthSession();
      clearMediaUrlCache();
      clearAvatarUrlCache();
      setLocalDbKey(null);
      setUser(null);
    },
    [],
  );

  const updateProfile = useCallback(
    async (payload: {
      display_name?: string;
      avatar_asset_id?: string | null;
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
      completeMfaLogin,
      completeOAuthExchange,
      register,
      logout,
      refreshUser,
      deleteAccount,
      updateProfile,
    }),
    [
      ready,
      user,
      localDbKey,
      login,
      completeMfaLogin,
      completeOAuthExchange,
      register,
      logout,
      refreshUser,
      deleteAccount,
      updateProfile,
    ],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider');
  return ctx;
}
