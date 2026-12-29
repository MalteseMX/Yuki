import type { AuthTokens, User, UserSettings } from '@yuki/core';
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { clearSignedMediaCache, httpClient, yukiApi } from '@/adapters/api.ts';
import { closeUserChatDB } from '@/adapters/chat-db.ts';

interface AuthContextValue {
  user: User | null;
  loading: boolean;
  login: (identifier: string, password: string) => Promise<AuthTokens>;
  completeMfaLogin: (mfaToken: string, code: string) => Promise<AuthTokens>;
  completeOAuthExchange: (code: string) => Promise<AuthTokens>;
  register: (input: {
    email: string;
    username: string;
    displayName?: string;
    password: string;
  }) => Promise<AuthTokens>;
  logout: () => Promise<void>;
  refreshUser: () => Promise<User | null>;
  updateProfile: (payload: {
    displayName?: string;
    avatarAssetId?: string | null;
    settings?: UserSettings;
  }) => Promise<User>;
  deleteAccount: (payload: {
    password?: string;
    totpCode?: string;
    confirmation: 'DELETE';
  }) => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(true);

  const handleForcedLogout = useCallback(() => {
    clearSignedMediaCache();
    closeUserChatDB();
    setUser(null);
  }, []);

  useEffect(() => {
    httpClient.registerSessionExpiredHandler(handleForcedLogout);
    return () => httpClient.registerSessionExpiredHandler(null);
  }, [handleForcedLogout]);

  useEffect(() => {
    let active = true;
    httpClient
      .hydrateSession()
      .then(async (stored) => {
        if (!active) return;
        if (!stored.refreshToken && !stored.accessToken) {
          setUser(null);
          return;
        }
        if (stored.user) {
          setUser(stored.user);
        }
        try {
          const fresh = await yukiApi.getMe();
          if (active) {
            setUser(fresh);
            await httpClient.saveCachedUser(fresh);
          }
        } catch {
          // If 401, sessionExpiredHandler clears user. On transient offline, keep cached user.
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const applyAuthenticatedTokens = useCallback(async (tokens: AuthTokens) => {
    if (!tokens.mfaRequired && tokens.accessToken) {
      await httpClient.saveSession(tokens);
      setUser(tokens.user);
    }
    return tokens;
  }, []);

  const login = useCallback(
    async (identifier: string, password: string) => {
      const tokens = await yukiApi.login(identifier, password);
      return applyAuthenticatedTokens(tokens);
    },
    [applyAuthenticatedTokens],
  );

  const completeMfaLogin = useCallback(
    async (mfaToken: string, code: string) => {
      const tokens = await yukiApi.verifyMfa(mfaToken, code);
      return applyAuthenticatedTokens(tokens);
    },
    [applyAuthenticatedTokens],
  );

  const completeOAuthExchange = useCallback(
    async (code: string) => {
      const tokens = await yukiApi.exchangeOAuthCode(code);
      return applyAuthenticatedTokens(tokens);
    },
    [applyAuthenticatedTokens],
  );

  const register = useCallback(
    async (input: {
      email: string;
      username: string;
      displayName?: string;
      password: string;
    }) => {
      const tokens = await yukiApi.register(input);
      return applyAuthenticatedTokens(tokens);
    },
    [applyAuthenticatedTokens],
  );

  const logout = useCallback(async () => {
    try {
      await yukiApi.logout();
    } catch {
      // ignore network error on logout
    }
    await httpClient.clearSession();
    clearSignedMediaCache();
    closeUserChatDB();
    setUser(null);
  }, []);

  const refreshUser = useCallback(async () => {
    const fresh = await yukiApi.getMe();
    setUser(fresh);
    await httpClient.saveCachedUser(fresh);
    return fresh;
  }, []);

  const updateProfile = useCallback(
    async (payload: {
      displayName?: string;
      avatarAssetId?: string | null;
      settings?: UserSettings;
    }) => {
      const updated = await yukiApi.updateMe(payload);
      setUser(updated);
      await httpClient.saveCachedUser(updated);
      return updated;
    },
    [],
  );

  const deleteAccount = useCallback(
    async (payload: { password?: string; totpCode?: string; confirmation: 'DELETE' }) => {
      await yukiApi.deleteAccount(payload);
      await httpClient.clearSession();
      clearSignedMediaCache();
      closeUserChatDB();
      setUser(null);
    },
    [],
  );

  const value = useMemo(
    () => ({
      user,
      loading,
      login,
      completeMfaLogin,
      completeOAuthExchange,
      register,
      logout,
      refreshUser,
      updateProfile,
      deleteAccount,
    }),
    [
      user,
      loading,
      login,
      completeMfaLogin,
      completeOAuthExchange,
      register,
      logout,
      refreshUser,
      updateProfile,
      deleteAccount,
    ],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

// oxlint-disable-next-line react/only-export-components
export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider');
  return ctx;
}
