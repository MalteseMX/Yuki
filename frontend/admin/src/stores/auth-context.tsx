import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { adminApi } from '@/lib/api/admin'
import {
  clearAdminSession,
  getStoredAdminIdentifier,
  getStoredAdminToken,
  setUnauthorizedHandler,
  storeAdminSession,
} from '@/lib/api/client'

interface AuthContextValue {
  isAuthenticated: boolean
  identifier: string
  login: (identifier: string, password: string) => Promise<void>
  logout: () => void
}

const AuthContext = createContext<AuthContextValue | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(() => getStoredAdminToken())
  const [identifier, setIdentifier] = useState<string>(() => getStoredAdminIdentifier())

  const logout = useCallback(() => {
    clearAdminSession()
    setToken(null)
    setIdentifier('')
  }, [])

  useEffect(() => {
    setUnauthorizedHandler(logout)
    return () => setUnauthorizedHandler(null)
  }, [logout])

  const login = useCallback(async (id: string, password: string) => {
    const trimmed = id.trim()
    const res = await adminApi.login(trimmed, password)
    storeAdminSession(res.accessToken, trimmed)
    setToken(res.accessToken)
    setIdentifier(trimmed)
  }, [])

  const value = useMemo<AuthContextValue>(
    () => ({
      isAuthenticated: Boolean(token),
      identifier,
      login,
      logout,
    }),
    [token, identifier, login, logout],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext)
  if (!ctx) {
    throw new Error('useAuth must be used inside AuthProvider')
  }
  return ctx
}
