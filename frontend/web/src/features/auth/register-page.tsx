import { ApiError, type PublicAuthConfig } from '@yuki/core';
import { Eye, EyeOff, Loader2, Lock, Mail, Moon, Sparkles, Sun, User } from 'lucide-react';
import { useEffect, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { yukiApi } from '@/adapters/api.ts';
import { FormField } from '@/components/common/form-field.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Input } from '@/components/ui/input.tsx';
import { TurnstileWidget } from '@/features/auth/turnstile-widget.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

export function RegisterPage() {
  const { t } = useAppTranslation();
  const { mode, setPreference } = useAppTheme();
  const { register } = useAuth();
  const navigate = useNavigate();

  const [authConfig, setAuthConfig] = useState<PublicAuthConfig>({
    registrationEnabled: true,
    turnstileEnabled: false,
    turnstileSiteKey: '',
    emailVerificationRequired: false,
  });
  const [email, setEmail] = useState('');
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [turnstileToken, setTurnstileToken] = useState('');
  const [turnstileResetKey, setTurnstileResetKey] = useState(0);
  const [errorMsg, setErrorMsg] = useState('');
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    let active = true;
    void yukiApi
      .getAuthConfig()
      .then((cfg) => {
        if (active) setAuthConfig(cfg);
      })
      .catch(() => {
        // fallback to defaults
      });
    return () => {
      active = false;
    };
  }, []);

  const handleRegister = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!authConfig.registrationEnabled) {
      setErrorMsg('当前已暂停公开注册');
      return;
    }
    const cleanEmail = email.trim();
    const cleanUsername = username.trim();
    if (!cleanEmail || !cleanUsername || !password) {
      setErrorMsg(t('auth.registrationMissing'));
      return;
    }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(cleanEmail)) {
      setErrorMsg(t('error.email'));
      return;
    }
    if (cleanUsername.length < 2 || cleanUsername.length > 64) {
      setErrorMsg(t('error.usernameLength'));
      return;
    }
    if (password.length < 8) {
      setErrorMsg(t('error.passwordLength'));
      return;
    }
    if (authConfig.turnstileEnabled && !turnstileToken) {
      setErrorMsg('请先完成人机安全验证');
      return;
    }
    setErrorMsg('');
    setSubmitting(true);
    try {
      await register({
        email: cleanEmail,
        username: cleanUsername,
        displayName: displayName.trim() || undefined,
        password,
        turnstileToken: authConfig.turnstileEnabled ? turnstileToken : undefined,
      });
      navigate('/onboarding', { replace: true });
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('auth.registrationFailed'));
      if (authConfig.turnstileEnabled) {
        setTurnstileToken('');
        setTurnstileResetKey((k) => k + 1);
      }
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
            {t('auth.createAccount')}
          </h1>
        </div>

        <form onSubmit={(e) => void handleRegister(e)} className="mt-6 space-y-3.5" noValidate>
          <FormField htmlFor="reg-email" label={t('auth.email')} required>
            <div className="relative">
              <Mail
                className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <Input
                id="reg-email"
                name="email"
                type="email"
                autoComplete="email"
                autoCapitalize="none"
                autoCorrect="off"
                spellCheck={false}
                enterKeyHint="next"
                required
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

          <FormField htmlFor="reg-username" label={t('auth.username')} required>
            <div className="relative">
              <User
                className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <Input
                id="reg-username"
                name="username"
                type="text"
                autoComplete="username"
                autoCapitalize="none"
                autoCorrect="off"
                spellCheck={false}
                enterKeyHint="next"
                required
                placeholder={t('auth.usernameHint')}
                value={username}
                onChange={(e) => {
                  setUsername(e.target.value);
                  if (errorMsg) setErrorMsg('');
                }}
                className="pl-9"
                disabled={submitting}
              />
            </div>
          </FormField>

          <FormField htmlFor="reg-nickname" label={t('auth.nickname')}>
            <div className="relative">
              <Sparkles
                className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <Input
                id="reg-nickname"
                name="name"
                type="text"
                autoComplete="name"
                enterKeyHint="next"
                placeholder={t('auth.nicknameHint')}
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                className="pl-9"
                disabled={submitting}
              />
            </div>
          </FormField>

          <FormField htmlFor="reg-password" label={t('auth.password')} required>
            <div className="relative">
              <Lock
                className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <Input
                id="reg-password"
                name="new-password"
                type={showPassword ? 'text' : 'password'}
                autoComplete="new-password"
                enterKeyHint="done"
                required
                placeholder={t('auth.passwordHint')}
                value={password}
                onChange={(e) => {
                  setPassword(e.target.value);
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

          {!authConfig.registrationEnabled ? (
            <p
              role="status"
              className="rounded-[10px] bg-(--status-warning-bg) px-3 py-2 text-[12.5px] text-(--status-warning-fg)"
            >
              当前站点已暂停公开注册，如需账号请联系管理员。
            </p>
          ) : null}

          {authConfig.turnstileEnabled && authConfig.turnstileSiteKey ? (
            <TurnstileWidget
              siteKey={authConfig.turnstileSiteKey}
              action="register"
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

          {errorMsg ? (
            <p
              role="alert"
              className="rounded-[10px] bg-(--status-danger-bg) px-3 py-2 text-[12.5px] text-(--status-danger-fg)"
            >
              {errorMsg}
            </p>
          ) : null}

          <Button
            type="submit"
            disabled={submitting || !authConfig.registrationEnabled}
            className="mt-1 h-10 w-full"
          >
            {submitting ? (
              <>
                <Loader2 className="size-4 animate-spin" aria-hidden="true" />
                {t('auth.signingUp')}
              </>
            ) : (
              t('auth.join')
            )}
          </Button>
        </form>

        <div className="mt-5 text-center">
          <button
            type="button"
            onClick={() => navigate('/login', { replace: true })}
            className="border-0 bg-transparent p-1 text-[13px] text-muted-foreground transition-colors hover:text-foreground"
          >
            {t('auth.hasAccount')}{' '}
            <span className="font-medium text-(--accent-text)">{t('auth.backToLogin')}</span>
          </button>
        </div>
      </div>
    </main>
  );
}
