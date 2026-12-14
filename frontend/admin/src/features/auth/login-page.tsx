import { useState } from 'react'
import type { FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { ArrowLeft, KeyRound, Loader2, Lock, Mail } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { getErrorMessage } from '@/lib/api/error-map'
import { useAuth } from '@/stores/auth-context'

export function LoginPage() {
  const { login, verifyMfa } = useAuth()
  const navigate = useNavigate()
  const [identifier, setIdentifier] = useState('')
  const [password, setPassword] = useState('')
  const [mfaToken, setMfaToken] = useState<string | null>(null)
  const [mfaCode, setMfaCode] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [errorMessage, setErrorMessage] = useState('')

  const handlePasswordSubmit = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!identifier.trim() || !password) {
      setErrorMessage('请输入管理员账号和密码')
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
    } finally {
      setSubmitting(false)
    }
  }

  const handleMfaSubmit = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (!mfaToken || !mfaCode.trim()) {
      setErrorMessage('请输入 6 位动态验证码或 8 位备用恢复码')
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
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div className="flex min-h-svh items-center justify-center bg-muted/30 px-4 py-12">
      <Card className="w-full max-w-sm shadow-sm">
        <CardHeader className="items-center space-y-3 pb-2 text-center">
          <img
            src="/favicon.svg"
            alt="Yuki"
            className="size-12 rounded-2xl shadow-xs"
          />
          <CardTitle className="text-xl font-semibold tracking-tight">
            {mfaToken ? '两步验证' : 'Yuki 管理后台'}
          </CardTitle>
          {mfaToken ? (
            <CardDescription>
              请输入身份验证器中的 6 位动态码或一次性备用恢复码
            </CardDescription>
          ) : null}
        </CardHeader>
        <CardContent>
          {mfaToken ? (
            <form onSubmit={(e) => void handleMfaSubmit(e)} className="space-y-4">
              <div className="space-y-1.5">
                <Label htmlFor="admin-mfa-code">验证码</Label>
                <div className="relative">
                  <KeyRound className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground" />
                  <Input
                    id="admin-mfa-code"
                    type="text"
                    inputMode="numeric"
                    autoComplete="one-time-code"
                    placeholder="6 位动态码或恢复码"
                    value={mfaCode}
                    onChange={(e) => setMfaCode(e.target.value)}
                    className="pl-9 font-mono tracking-wider"
                    disabled={submitting}
                    autoFocus
                  />
                </div>
              </div>

              {errorMessage ? (
                <p
                  className="rounded-xl bg-destructive/10 px-3 py-2 text-xs text-destructive"
                  role="alert"
                >
                  {errorMessage}
                </p>
              ) : null}

              <Button type="submit" className="w-full" disabled={submitting}>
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
                <ArrowLeft className="size-3.5" />
                返回密码登录
              </Button>
            </form>
          ) : (
            <form onSubmit={(e) => void handlePasswordSubmit(e)} className="space-y-4">
              <div className="space-y-1.5">
                <Label htmlFor="admin-identifier">管理员账号</Label>
                <div className="relative">
                  <Mail className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground" />
                  <Input
                    id="admin-identifier"
                    type="text"
                    autoComplete="username"
                    placeholder="admin@example.com"
                    value={identifier}
                    onChange={(e) => setIdentifier(e.target.value)}
                    className="pl-9"
                    disabled={submitting}
                    autoFocus
                  />
                </div>
              </div>

              <div className="space-y-1.5">
                <Label htmlFor="admin-password">登录密码</Label>
                <div className="relative">
                  <Lock className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground" />
                  <Input
                    id="admin-password"
                    type="password"
                    autoComplete="current-password"
                    placeholder="请输入密码"
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    className="pl-9"
                    disabled={submitting}
                  />
                </div>
              </div>

              {errorMessage ? (
                <p
                  className="rounded-xl bg-destructive/10 px-3 py-2 text-xs text-destructive"
                  role="alert"
                >
                  {errorMessage}
                </p>
              ) : null}

              <Button type="submit" className="w-full" disabled={submitting}>
                {submitting ? (
                  <>
                    <Loader2 className="size-4 animate-spin" />
                    正在验证…
                  </>
                ) : (
                  '登录'
                )}
              </Button>
            </form>
          )}
        </CardContent>
      </Card>
    </div>
  )
}
