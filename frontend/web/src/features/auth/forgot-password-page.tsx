import { ApiError, type PublicAuthConfig } from '@yuki/core';
import { ArrowLeft, Eye, EyeOff, KeyRound, Loader2, Lock, Mail, Moon, Sun } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { FormField } from '@/components/common/form-field.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Input } from '@/components/ui/input.tsx';
import { TurnstileWidget } from '@/features/auth/turnstile-widget.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

export function ForgotPasswordPage() {
  const { t } = useAppTranslation();
  const { mode, setPreference } = useAppTheme();
  const navigate = useNavigate();

  const [authConfig, setAuthConfig] = useState<PublicAuthConfig>({
    registrationEnabled: true,
    turnstileEnabled: false,
    turnstileSiteKey: '',
    emailVerificationRequired: false,
    passwordResetEnabled: true,
  });
  const [email, setEmail] = useState('');
  const [code, setCode] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [turnstileToken, setTurnstileToken] = useState('');
  const [turnstileResetKey, setTurnstileResetKey] = useState(0);
  const [sendingCode, setSendingCode] = useState(false);
  const [cooldown, setCooldown] = useState(0);
  const [codeHint, setCodeHint] = useState('');
  const [errorMsg, setErrorMsg] = useState('');
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    let active = true;
    void yukiApi
      .getAuthConfig()
      .then((cfg) => {
        if (active) setAuthConfig(cfg);
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (cooldown <= 0) return;
    const timer = window.setInterval(() => {
      setCooldown((prev) => (prev > 1 ? prev - 1 : 0));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [cooldown]);

  const handleSendCode = async () => {
    const cleanEmail = email.trim();
    if (!cleanEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(cleanEmail)) {
      setErrorMsg(t('error.email'));
      return;
    }
    if (authConfig.turnstileEnabled && !turnstileToken) {
      setErrorMsg('请先完成人机安全验证，再获取重置验证码');
      return;
    }
    setErrorMsg('');
    setCodeHint('');
    setSendingCode(true);
    try {
      const res = await yukiApi.requestPasswordReset({
        email: cleanEmail,
        turnstileToken: authConfig.turnstileEnabled ? turnstileToken : undefined,
      });
      setCooldown(res.cooldownSeconds || 60);
      setCodeHint('若该邮箱已注册，验证码已发送（10 分钟内有效）');
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : '验证码发送失败，请稍后重试');
    } finally {
      setSendingCode(false);
      if (authConfig.turnstileEnabled) {
        setTurnstileToken('');
        setTurnstileResetKey((k) => k + 1);
      }
    }
  };

  const handleReset = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const cleanEmail = email.trim();
    const cleanCode = code.trim();
    if (!cleanEmail || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(cleanEmail)) {
      setErrorMsg(t('error.email'));
      return;
    }
    if (!/^\d{6}$/.test(cleanCode)) {
      setErrorMsg('请输入 6 位数字邮箱验证码');
      return;
    }
    if (newPassword.length < 8) {
      setErrorMsg(t('error.passwordLength'));
      return;
    }
    setErrorMsg('');
    setSubmitting(true);
    try {
      await yukiApi.resetPassword({
        email: cleanEmail,
        code: cleanCode,
        newPassword,
      });
      toast.success('密码已重置，请使用新密码登录');
      navigate('/login', { replace: true });
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : '密码重置失败，请检查验证码');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <main className="relative flex min-h-dvh items-center justify-center bg-(--bg-grouped) px-4 py-12">
      <div className="yuki-window-drag fixed inset-x-0 top-0 h-12" aria-hidden="true" />
      <div className="yuki-topbar-clearance fixed top-3 right-3 z-20 flex items-center gap-1.5">
        <Button
          type="button"
          variant="ghost"
          size="icon-sm"
          aria-label={mode === 'dark' ? t('profile.light') : t('profile.dark')}
          onClick={() => setPreference(mode === 'dark' ? 'light' : 'dark')}
          className="rounded-full text-muted-foreground hover:text-foreground"
        >
          {mode === 'dark' ? (
            <Sun className="size-4" strokeWidth={1.75} aria-hidden="true" />
          ) : (
            <Moon className="size-4" strokeWidth={1.75} aria-hidden="true" />
          )}
        </Button>
      </div>

      <div className="apple-surface w-full max-w-[408px] rounded-[24px] p-8">
        <div className="flex flex-col items-center text-center">
          <img src="/icon.png" alt="Yuki" className="size-12 rounded-[14px] object-cover shadow-xs" />
          <h1 className="mt-4 text-[21px] font-semibold tracking-[-0.015em] text-foreground">
            重置密码
          </h1>
          <p className="mt-1 text-[13px] text-muted-foreground">
            通过注册邮箱接收 6 位验证码以设置新密码
          </p>
        </div>

        <form onSubmit={(e) => void handleReset(e)} className="mt-6 space-y-3.5" noValidate>
          <FormField htmlFor="reset-email" label={t('auth.email')} required>
            <div className="relative">
              <Mail
                className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <Input
                id="reset-email"
                name="email"
                type="email"
                autoComplete="email"
                autoCapitalize="none"
                autoCorrect="off"
                spellCheck={false}
                placeholder="name@example.com"
                value={email}
                onChange={(e) => {
                  setEmail(e.target.value);
                  if (errorMsg) setErrorMsg('');
                }}
                className="pl-9"
                disabled={submitting}
              />
            </div>
          </FormField>

          {authConfig.turnstileEnabled && authConfig.turnstileSiteKey ? (
            <TurnstileWidget
              siteKey={authConfig.turnstileSiteKey}
              action="password_reset"
              theme={mode === 'dark' ? 'dark' : 'light'}
              resetKey={turnstileResetKey}
              onToken={(tok) => {
                setTurnstileToken(tok);
                if (tok && errorMsg) setErrorMsg('');
              }}
              onExpire={() => setTurnstileToken('')}
              onError={(msg) => setErrorMsg(msg)}
            />
          ) : null}

          <FormField htmlFor="reset-code" label="邮箱验证码" required>
            <div className="flex items-center gap-2">
              <div className="relative flex-1">
                <KeyRound
                  className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                  strokeWidth={1.75}
                  aria-hidden="true"
                />
                <Input
                  id="reset-code"
                  name="one-time-code"
                  type="text"
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  maxLength={6}
                  placeholder="6 位数字验证码"
                  value={code}
                  onChange={(e) => {
                    setCode(e.target.value.replace(/\D+/g, '').slice(0, 6));
                    if (errorMsg) setErrorMsg('');
                  }}
                  className="pl-9 font-mono tracking-[0.18em]"
                  disabled={submitting}
                />
              </div>
              <Button
                type="button"
                variant="outline"
                className="h-9 shrink-0 px-3 text-xs"
                disabled={sendingCode || submitting || cooldown > 0}
                onClick={() => void handleSendCode()}
              >
                {sendingCode ? (
                  <Loader2 className="size-3.5 animate-spin" aria-hidden="true" />
                ) : cooldown > 0 ? (
                  `${cooldown}s`
                ) : (
                  '获取验证码'
                )}
              </Button>
            </div>
            {codeHint ? <p className="mt-1 text-[12px] text-(--accent-text)">{codeHint}</p> : null}
          </FormField>

          <FormField htmlFor="reset-new-password" label="新密码" required>
            <div className="relative">
              <Lock
                className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <Input
                id="reset-new-password"
                name="new-password"
                type={showPassword ? 'text' : 'password'}
                autoComplete="new-password"
                placeholder={t('auth.passwordHint')}
                value={newPassword}
                onChange={(e) => {
                  setNewPassword(e.target.value);
                  if (errorMsg) setErrorMsg('');
                }}
                className="pr-9 pl-9"
                disabled={submitting}
              />
              <Button
                type="button"
                variant="ghost"
                size="icon-xs"
                onClick={() => setShowPassword((prev) => !prev)}
                aria-label={showPassword ? t('auth.hidePassword') : t('auth.showPassword')}
                aria-pressed={showPassword}
                className="absolute top-1/2 right-1.5 -translate-y-1/2 text-muted-foreground hover:text-foreground"
              >
                {showPassword ? (
                  <EyeOff className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
                ) : (
                  <Eye className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
                )}
              </Button>
            </div>
          </FormField>

          {errorMsg ? (
            <p
              role="alert"
              className="rounded-[10px] bg-(--status-danger-bg) px-3 py-2 text-[12.5px] text-(--status-danger-fg)"
            >
              {errorMsg}
            </p>
          ) : null}

          <Button type="submit" disabled={submitting} className="mt-1 h-10 w-full">
            {submitting ? (
              <>
                <Loader2 className="size-4 animate-spin" aria-hidden="true" />
                重置中…
              </>
            ) : (
              '确认重置密码'
            )}
          </Button>
        </form>

        <div className="mt-5 text-center">
          <button
            type="button"
            onClick={() => navigate('/login', { replace: true })}
            className="inline-flex items-center gap-1 border-0 bg-transparent p-1 text-[13px] text-muted-foreground transition-colors hover:text-foreground"
          >
            <ArrowLeft className="size-3.5" strokeWidth={1.75} />
            {t('auth.backToLogin')}
          </button>
        </div>
      </div>
    </main>
  );
}
