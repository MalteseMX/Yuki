import { describe, expect, it } from 'vitest'
import { AdminApiError, translateApiError } from '@/lib/api/error-map'

describe('translateApiError', () => {
  it('distinguishes login 403 from in-app RBAC 403', () => {
    const loginErr = translateApiError(403, 'forbidden', '', true)
    const inAppErr = translateApiError(403, 'forbidden', '', false)
    expect(loginErr).toContain('登录权限')
    expect(inAppErr).toContain('无权执行此操作')
  })

  it('surfaces explicit auditor read-only message', () => {
    const err = new AdminApiError(403, 'forbidden', 'auditor role is read-only', false)
    expect(err.userMessage).toContain('只读审计角色')
  })

  it('surfaces super_admin requirement', () => {
    const err = new AdminApiError(403, 'forbidden', 'Requires super_admin role', false)
    expect(err.userMessage).toContain('超级管理员')
  })
})
