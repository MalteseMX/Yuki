const ERROR_CODE_LABELS: Record<string, string> = {
  invalid_input: '请检查填写的参数是否正确',
  validation_error: '提交的信息不符合要求，请检查后重试',
  unauthorized: '登录状态已过期，请重新登录',
  forbidden: '当前管理员角色无权执行此操作',
  not_found: '请求的资源不存在或已被移除',
  conflict: '数据已变更或存在冲突，请刷新后重试',
  rate_limited: '操作过于频繁，请稍后再试',
  insufficient_credits: '账号可用额度不足',
  internal_error: '服务暂时不可用，请稍后重试',
}

export class AdminApiError extends Error {
  readonly status: number
  readonly code: string
  readonly rawMessage: string
  readonly userMessage: string

  constructor(status: number, code: string, rawMessage?: string, isAuthEndpoint = false) {
    const translated = translateApiError(status, code, rawMessage, isAuthEndpoint)
    super(translated)
    this.name = 'AdminApiError'
    this.status = status
    this.code = code
    this.rawMessage = rawMessage ?? ''
    this.userMessage = translated
  }
}

export function translateApiError(
  status: number,
  code?: string,
  rawMessage?: string,
  isAuthEndpoint = false,
): string {
  const lowerMsg = (rawMessage ?? '').toLowerCase()

  if (lowerMsg.includes('invalid credentials') || lowerMsg.includes('bad credentials')) {
    return '管理员账号或密码不正确'
  }
  if (lowerMsg.includes('suspended') || lowerMsg.includes('disabled')) {
    return '该管理员账号已被停用，请联系超级管理员'
  }
  if (lowerMsg.includes('super_admin') || lowerMsg.includes('super admin')) {
    return '仅超级管理员可执行此操作'
  }
  if (lowerMsg.includes('read-only') || lowerMsg.includes('auditor')) {
    return '当前账号为只读审计角色，不支持修改或删除操作'
  }
  if (lowerMsg.includes('regex') || lowerMsg.includes('pattern')) {
    return '规则中的匹配表达式格式不正确，请修正后再发布'
  }
  if (lowerMsg.includes('strictly before')) {
    return '开始时间必须早于结束时间'
  }

  if (status === 403) {
    return isAuthEndpoint
      ? '当前账号无管理后台登录权限，请使用管理员账号'
      : '当前管理员角色无权执行此操作（如需变更权限请联系超级管理员）'
  }

  const normalizedCode = (code ?? '').trim().toLowerCase()
  if (normalizedCode && ERROR_CODE_LABELS[normalizedCode]) {
    return ERROR_CODE_LABELS[normalizedCode]
  }
  if (status === 401) {
    return isAuthEndpoint ? '管理员账号、密码或验证码不正确' : ERROR_CODE_LABELS.unauthorized
  }
  if (status === 404) {
    return ERROR_CODE_LABELS.not_found
  }
  if (status === 409) {
    return ERROR_CODE_LABELS.conflict
  }
  if (status === 429) {
    return ERROR_CODE_LABELS.rate_limited
  }
  if (status >= 500) {
    return ERROR_CODE_LABELS.internal_error
  }
  return '操作未能完成，请检查输入后重试'
}

export function getErrorMessage(err: unknown): string {
  if (err instanceof AdminApiError) {
    return err.userMessage
  }
  if (err instanceof TypeError) {
    return '无法连接服务端，请检查网络或服务状态'
  }
  return '操作未能完成，请稍后重试'
}
