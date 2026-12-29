import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { adminApi } from '@/lib/api/admin'
import {
  clearAdminSession,
  getStoredAdminIdentifier,
  getStoredAdminToken,
  setUnauthorizedHandler,
  storeAdminSession,
} from '@/lib/api/client'
import type { AdminAccountView, AdminRole } from '@/lib/types/admin'

export interface LoginOutcome {
  mfaRequired: boolean
  mfaToken?: string
}

interface AuthContextValue {
  isAuthenticated: boolean
  identifier: string
  admin: AdminAccountView | null
  role: AdminRole | null
  canWrite: boolean
  isSuperAdmin: boolean
  isReadOnly: boolean
  login: (identifier: string, password: string) => Promise<LoginOutcome>
  verifyMfa: (mfaToken: string, code: string, identifier: string) => Promise<void>
  updateAdminLocal: (patch: Partial<AdminAccountView>) => void
  logout: () => void
}

const AuthContext = createContext<AuthContextValue | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const [token, setToken] = useState<string | null>(() => getStoredAdminToken())
  const [identifier, setIdentifier] = useState<string>(() => getStoredAdminIdentifier())
  const [admin, setAdmin] = useState<AdminAccountView | null>(null)

  const logout = useCallback(() => {
    clearAdminSession()
    queryClient.clear()
    setToken(null)
    setIdentifier('')
    setAdmin(null)
  }, [queryClient])

  useEffect(() => {
    setUnauthorizedHandler(logout)
    return () => setUnauthorizedHandler(null)
  }, [logout])

  useEffect(() => {
    if (!token) {
      return
    }
    let active = true
    adminApi
      .getMyProfile()
      .then((res) => {
        if (active && res.admin) {
          setAdmin(res.admin)
          if (res.admin.email) {
            setIdentifier(res.admin.email)
          }
        }
      })
      .catch(() => undefined)
    return () => {
      active = false
    }
  }, [token])

  const login = useCallback(
    async (id: string, password: string): Promise<LoginOutcome> => {
      const trimmed = id.trim()
      const res = await adminApi.login(trimmed, password)
      if (res.mfaRequired && res.mfaToken) {
        return { mfaRequired: true, mfaToken: res.mfaToken }
      }
      if (!res.accessToken) {
        throw new Error('登录响应缺少访问令牌')
      }
      queryClient.clear()
      storeAdminSession(res.accessToken, res.admin?.email || trimmed)
      setToken(res.accessToken)
      setIdentifier(res.admin?.email || trimmed)
      if (res.admin) {
        setAdmin(res.admin)
      }
      return { mfaRequired: false }
    },
    [queryClient],
  )

  const verifyMfa = useCallback(
    async (mfaToken: string, code: string, id: string) => {
      const trimmed = id.trim()
      const res = await adminApi.verifyMfa(mfaToken, code.trim())
      if (!res.accessToken) {
        throw new Error('两步验证未返回访问令牌')
      }
      queryClient.clear()
      storeAdminSession(res.accessToken, res.admin?.email || trimmed)
      setToken(res.accessToken)
      setIdentifier(res.admin?.email || trimmed)
      if (res.admin) {
        setAdmin(res.admin)
      }
    },
    [queryClient],
  )

  const updateAdminLocal = useCallback((patch: Partial<AdminAccountView>) => {
    setAdmin((prev) => (prev ? { ...prev, ...patch } : prev))
  }, [])

  const role: AdminRole | null = admin?.role ?? null
  const isSuperAdmin = role === 'super_admin'
  const canWrite = role === 'super_admin' || role === 'admin'
  const isReadOnly = role === 'auditor'

  const value = useMemo<AuthContextValue>(
    () => ({
      isAuthenticated: Boolean(token),
      identifier,
      admin,
      role,
      canWrite,
      isSuperAdmin,
      isReadOnly,
      login,
      verifyMfa,
      updateAdminLocal,
      logout,
    }),
    [
      token,
      identifier,
      admin,
      role,
      canWrite,
      isSuperAdmin,
      isReadOnly,
      login,
      verifyMfa,
      updateAdminLocal,
      logout,
    ],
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
