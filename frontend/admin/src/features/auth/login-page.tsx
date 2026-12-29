import { useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { ArrowLeft, Eye, EyeOff, KeyRound, Loader2, Lock, Mail, Moon, Sun } from 'lucide-react'
import { toast } from 'sonner'
import { FormField } from '@/components/common/form-field'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { getErrorMessage } from '@/lib/api/error-map'
import { useAuth } from '@/stores/auth-context'
import { useColorScheme } from '@/stores/color-scheme-context'

export function LoginPage() {
  const { login, verifyMfa } = useAuth()
  const { resolvedScheme, toggleScheme } = useColorScheme()
  const navigate = useNavigate()
  const identifierRef = useRef<HTMLInputElement>(null)
  const passwordRef = useRef<HTMLInputElement>(null)
  const mfaInputRef = useRef<HTMLInputElement>(null)

  const [identifier, setIdentifier] = useState('')
  const [password, setPassword] = useState('')
  const [showPassword, setShowPassword] = useState(false)
  const [mfaToken, setMfaToken] = useState<string | null>(null)
  const [mfaCode, setMfaCode] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [errorMessage, setErrorMessage] = useState('')

  const handlePasswordSubmit = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!identifier.trim()) {
      setErrorMessage('请输入管理员账号')
      identifierRef.current?.focus()
      return
    }
    if (!password) {
      setErrorMessage('请输入登录密码')
      passwordRef.current?.focus()
      return
    }
    setSubmitting(true)
    setErrorMessage('')
    try {
      const outcome = await login(identifier, password)
      if (outcome.mfaRequired && outcome.mfaToken) {
        setMfaToken(outcome.mfaToken)
        setMfaCode('')
        return
      }
      toast.success('登录成功')
      navigate('/', { replace: true })
    } catch (err) {
      setErrorMessage(getErrorMessage(err))
      passwordRef.current?.focus()
    } finally {
      setSubmitting(false)
    }
  }

  const handleMfaSubmit = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!mfaToken || !mfaCode.trim()) {
      setErrorMessage('请输入 6 位动态验证码或 8 位备用恢复码')
      mfaInputRef.current?.focus()
      return
    }
    setSubmitting(true)
    setErrorMessage('')
    try {
      await verifyMfa(mfaToken, mfaCode, identifier)
      toast.success('两步验证通过，欢迎回来')
      navigate('/', { replace: true })
    } catch (err) {
      setErrorMessage(getErrorMessage(err))
      mfaInputRef.current?.focus()
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <main className="relative flex min-h-dvh items-center justify-center bg-(--bg-grouped) px-4 py-12">
      <Button
        type="button"
        variant="ghost"
        size="icon-sm"
        aria-label={resolvedScheme === 'dark' ? '切换为浅色模式' : '切换为深色模式'}
        onClick={toggleScheme}
        className="fixed top-4 right-4 rounded-full text-muted-foreground hover:text-foreground"
      >
        {resolvedScheme === 'dark' ? (
          <Sun className="size-4" strokeWidth={1.75} aria-hidden="true" />
        ) : (
          <Moon className="size-4" strokeWidth={1.75} aria-hidden="true" />
        )}
      </Button>
      <div className="apple-surface w-full max-w-[392px] rounded-[24px] p-8">
        <div className="flex flex-col items-center text-center">
          <img src="/favicon.svg" alt="Yuki" className="size-13 rounded-[14px] shadow-xs" />
          <h1 className="mt-4 text-[22px] font-semibold tracking-[-0.015em] text-foreground">
            {mfaToken ? '两步验证' : 'Yuki 管理后台'}
          </h1>
          <p className="mt-1 text-[13px] text-muted-foreground">
            {mfaToken
              ? '输入身份验证器中的 6 位动态码或备用恢复码'
              : '使用管理员账号登录运行时控制中心'}
          </p>
        </div>

        <div className="mt-6">
          {mfaToken ? (
            <form onSubmit={(e) => void handleMfaSubmit(e)} className="space-y-4" noValidate>
              <FormField htmlFor="admin-mfa-code" label="验证码" required>
                <div className="relative">
                  <KeyRound
                    className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                    strokeWidth={1.75}
                    aria-hidden="true"
                  />
                  <Input
                    ref={mfaInputRef}
                    id="admin-mfa-code"
                    name="mfaCode"
                    type="text"
                    inputMode="numeric"
                    autoComplete="one-time-code"
                    enterKeyHint="done"
                    spellCheck={false}
                    required
                    placeholder="6 位动态码或恢复码"
                    value={mfaCode}
                    onChange={(e) => {
                      setMfaCode(e.target.value)
                      if (errorMessage) setErrorMessage('')
                    }}
                    className="pl-9 font-mono tracking-wider"
                    disabled={submitting}
                    autoFocus
                  />
                </div>
              </FormField>

              {errorMessage ? (
                <p
                  className="rounded-[10px] bg-(--status-danger-bg) px-3 py-2 text-xs font-medium text-(--status-danger-fg)"
                  role="alert"
                >
                  {errorMessage}
                </p>
              ) : null}

              <Button type="submit" size="lg" className="w-full" disabled={submitting}>
                {submitting ? (
                  <>
                    <Loader2 className="size-4 animate-spin" />
                    正在验证…
                  </>
                ) : (
                  '完成登录'
                )}
              </Button>

              <Button
                type="button"
                variant="ghost"
                className="w-full text-xs text-muted-foreground"
                disabled={submitting}
                onClick={() => {
                  setMfaToken(null)
                  setMfaCode('')
                  setErrorMessage('')
                }}
              >
                <ArrowLeft className="size-3.5" strokeWidth={1.75} />
                返回密码登录
              </Button>
            </form>
          ) : (
            <form onSubmit={(e) => void handlePasswordSubmit(e)} className="space-y-4" noValidate>
              <FormField htmlFor="admin-identifier" label="管理员账号" required>
                <div className="relative">
                  <Mail
                    className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                    strokeWidth={1.75}
                    aria-hidden="true"
                  />
                  <Input
                    ref={identifierRef}
                    id="admin-identifier"
                    name="username"
                    type="email"
                    autoComplete="username"
                    autoCapitalize="none"
                    spellCheck={false}
                    enterKeyHint="next"
                    required
                    placeholder="admin@example.com"
                    value={identifier}
                    onChange={(e) => {
                      setIdentifier(e.target.value)
                      if (errorMessage) setErrorMessage('')
                    }}
                    className="pl-9"
                    disabled={submitting}
                    autoFocus
                  />
                </div>
              </FormField>

              <FormField htmlFor="admin-password" label="登录密码" required>
                <div className="relative">
                  <Lock
                    className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                    strokeWidth={1.75}
                    aria-hidden="true"
                  />
                  <Input
                    ref={passwordRef}
                    id="admin-password"
                    name="password"
                    type={showPassword ? 'text' : 'password'}
                    autoComplete="current-password"
                    enterKeyHint="done"
                    required
                    placeholder="请输入登录密码"
                    value={password}
                    onChange={(e) => {
                      setPassword(e.target.value)
                      if (errorMessage) setErrorMessage('')
                    }}
                    className="pr-10 pl-9"
                    disabled={submitting}
                  />
                  <button
                    type="button"
                    aria-pressed={showPassword}
                    aria-label={showPassword ? '隐藏密码' : '显示密码'}
                    onClick={() => setShowPassword((v) => !v)}
                    className="absolute top-1/2 right-2.5 flex size-7 -translate-y-1/2 items-center justify-center rounded-md text-muted-foreground hover:text-foreground"
                  >
                    {showPassword ? <EyeOff className="size-4" /> : <Eye className="size-4" />}
                  </button>
                </div>
              </FormField>

              {errorMessage ? (
                <p
                  className="rounded-[10px] bg-(--status-danger-bg) px-3 py-2 text-xs font-medium text-(--status-danger-fg)"
                  role="alert"
                >
                  {errorMessage}
                </p>
              ) : null}

              <Button type="submit" size="lg" className="w-full" disabled={submitting}>
                {submitting ? (
                  <>
                    <Loader2 className="size-4 animate-spin" />
                    正在登录…
                  </>
                ) : (
                  '登录管理后台'
                )}
              </Button>
            </form>
          )}
        </div>
      </div>
    </main>
  )
}
