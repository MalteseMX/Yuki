import { create } from 'zustand';
import { api, clearTokens, getAccessToken, setTokens } from '@/lib/api';
import type { CreditAccountView, UserProfile } from '@/lib/types';

interface AuthState {
  user: UserProfile | null;
  credits: CreditAccountView | null;
  bootstrapping: boolean;
  error: string | null;
  bootstrap: () => Promise<void>;
  login: (email: string, password: string) => Promise<void>;
  register: (email: string, password: string, displayName: string) => Promise<void>;
  refreshCredits: () => Promise<void>;
  logout: () => Promise<void>;
}

export const useAuthStore = create<AuthState>((set) => ({
  user: null,
  credits: null,
  bootstrapping: true,
  error: null,

  bootstrap: async () => {
    if (!getAccessToken()) {
      set({ user: null, credits: null, bootstrapping: false });
      return;
    }
    try {
      const [user, credits] = await Promise.all([api.me(), api.creditAccount()]);
      set({ user, credits, bootstrapping: false, error: null });
    } catch {
      clearTokens();
      set({ user: null, credits: null, bootstrapping: false });
    }
  },

  login: async (email, password) => {
    set({ error: null });
    const pair = await api.login(email, password);
    setTokens(pair);
    const [user, credits] = await Promise.all([api.me(), api.creditAccount()]);
    set({ user, credits, error: null });
  },

  register: async (email, password, displayName) => {
    set({ error: null });
    const pair = await api.register(email, password, displayName);
    setTokens(pair);
    const [user, credits] = await Promise.all([api.me(), api.creditAccount()]);
    set({ user, credits, error: null });
  },

  refreshCredits: async () => {
    try {
      const credits = await api.creditAccount();
      set({ credits });
    } catch {
      // ignore transient errors
    }
  },

  logout: async () => {
    try {
      await api.logout();
    } catch {
      // clear local session regardless
    }
    clearTokens();
    set({ user: null, credits: null });
  },
}));
