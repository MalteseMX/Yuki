import { AdminApiError } from '@/lib/api/error-map'
import type { ApiErrorBody } from '@/lib/types/admin'

const TOKEN_STORAGE_KEY = 'yuki_admin_access_token'
const EMAIL_STORAGE_KEY = 'yuki_admin_identifier'

let unauthorizedHandler: (() => void) | null = null

export function setUnauthorizedHandler(handler: (() => void) | null): void {
  unauthorizedHandler = handler
}

export function getStoredAdminToken(): string | null {
  try {
    return window.sessionStorage.getItem(TOKEN_STORAGE_KEY)
  } catch {
    return null
  }
}

export function getStoredAdminIdentifier(): string {
  try {
    return window.sessionStorage.getItem(EMAIL_STORAGE_KEY) ?? ''
  } catch {
    return ''
  }
}

export function storeAdminSession(token: string, identifier: string): void {
  try {
    window.sessionStorage.setItem(TOKEN_STORAGE_KEY, token)
    window.sessionStorage.setItem(EMAIL_STORAGE_KEY, identifier)
  } catch {
    // Ignore storage quota / private mode errors
  }
}

export function clearAdminSession(): void {
  try {
    window.sessionStorage.removeItem(TOKEN_STORAGE_KEY)
    window.sessionStorage.removeItem(EMAIL_STORAGE_KEY)
  } catch {
    // Ignore
  }
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'
  auth?: boolean
  body?: unknown
  query?: Record<string, string | number | boolean | undefined | null>
  signal?: AbortSignal
}

export const DEFAULT_API_BASE_URL = 'https://yuki.maltese.app'

function resolveApiPrefix(): string {
  const raw = (import.meta.env.VITE_API_BASE_URL as string | undefined)?.trim()
  if (raw === 'same-origin') return ''
  if (raw) return raw.replace(/\/+$/, '')
  if (
    typeof window !== 'undefined' &&
    (window.location?.protocol === 'http:' || window.location?.protocol === 'https:')
  ) {
    return ''
  }
  return DEFAULT_API_BASE_URL
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { method = 'GET', auth = true, body, query, signal } = options
  const url = buildUrl(`${resolveApiPrefix()}/api/v1${path}`, query)

  const headers: Record<string, string> = {
    Accept: 'application/json',
  }
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json'
  }
  if (auth) {
    const token = getStoredAdminToken()
    if (token) {
      headers.Authorization = `Bearer ${token}`
    }
  }

  const response = await fetch(url, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
    signal,
  })

  if (response.status === 204) {
    return undefined as T
  }

  let parsed: unknown = null
  const contentType = response.headers.get('content-type') ?? ''
  if (contentType.includes('application/json')) {
    try {
      parsed = await response.json()
    } catch {
      parsed = null
    }
  }

  if (!response.ok) {
    const errBody = (parsed && typeof parsed === 'object' ? parsed : {}) as ApiErrorBody
    if (response.status === 401 && auth) {
      clearAdminSession()
      unauthorizedHandler?.()
    }
    throw new AdminApiError(response.status, errBody.code ?? '', errBody.error, !auth)
  }

  return parsed as T
}

function buildUrl(
  basePath: string,
  query?: Record<string, string | number | boolean | undefined | null>,
): string {
  if (!query) {
    return basePath
  }
  const params = new URLSearchParams()
  for (const [k, v] of Object.entries(query)) {
    if (v !== undefined && v !== null && String(v).trim() !== '') {
      params.set(k, String(v))
    }
  }
  const qs = params.toString()
  return qs ? `${basePath}?${qs}` : basePath
}
