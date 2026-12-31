import { ApiError } from '@yuki/core';
import { Eye, EyeOff, Loader2, Lock, Mail, Moon, Sun } from 'lucide-react';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { yukiApi } from '@/adapters/api.ts';
import { FormField } from '@/components/common/form-field.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Input } from '@/components/ui/input.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

export function LoginPage() {
  const { t } = useAppTranslation();
  const { mode, setPreference } = useAppTheme();
  const { login } = useAuth();
  const navigate = useNavigate();

  const identifierRef = useRef<HTMLInputElement>(null);
  const passwordRef = useRef<HTMLInputElement>(null);

  const [identifier, setIdentifier] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [passwordResetEnabled, setPasswordResetEnabled] = useState(false);

  useEffect(() => {
    let active = true;
    void yukiApi
      .getAuthConfig()
      .then((cfg) => {
        if (active) setPasswordResetEnabled(Boolean(cfg.passwordResetEnabled));
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, []);

  const toggleScheme = () => {
    setPreference(mode === 'dark' ? 'light' : 'dark');
  };

  const handleLogin = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const idTrim = identifier.trim();
    if (!idTrim) {
      setErrorMsg(t('auth.loginMissing'));
      identifierRef.current?.focus();
      return;
    }
    if (!password) {
      setErrorMsg(t('auth.loginMissing'));
      passwordRef.current?.focus();
      return;
    }
    setErrorMsg('');
    setSubmitting(true);
    try {
      await login(idTrim, password);
      navigate('/chats', { replace: true });
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('auth.loginFailed'));
      passwordRef.current?.focus();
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
          onClick={toggleScheme}
          className="rounded-full text-muted-foreground hover:text-foreground"
        >
          {mode === 'dark' ? (
            <Sun className="size-4" strokeWidth={1.75} aria-hidden="true" />
          ) : (
            <Moon className="size-4" strokeWidth={1.75} aria-hidden="true" />
          )}
        </Button>
      </div>

      <div className="apple-surface w-full max-w-[392px] rounded-[24px] p-8">
        <div className="flex flex-col items-center text-center">
          <img src="/icon.png" alt="Yuki" className="size-13 rounded-[14px] object-cover shadow-xs" />
          <h1 className="mt-4 text-[22px] font-semibold tracking-[-0.015em] text-foreground">
            Yuki
          </h1>
          <p className="mt-1 text-[13px] text-muted-foreground">
            {t('auth.login')}
          </p>
        </div>

        <form onSubmit={(e) => void handleLogin(e)} className="mt-6 space-y-4" noValidate>
          <FormField htmlFor="login-identifier" label={t('auth.account')} required>
            <div className="relative">
              <Mail
                className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <Input
                ref={identifierRef}
                id="login-identifier"
                name="username"
                type="text"
                autoComplete="username"
                autoCapitalize="none"
                autoCorrect="off"
                enterKeyHint="next"
                spellCheck={false}
                required
                placeholder={t('auth.usernameOrEmail')}
                value={identifier}
                onChange={(e) => {
                  setIdentifier(e.target.value);
                  if (errorMsg) setErrorMsg('');
                }}
                className="pl-9"
                disabled={submitting}
              />
            </div>
          </FormField>

          <FormField htmlFor="login-password" label={t('auth.password')} required>
            <div className="relative">
              <Lock
                className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <Input
                ref={passwordRef}
                id="login-password"
                name="password"
                type={showPassword ? 'text' : 'password'}
                autoComplete="current-password"
                enterKeyHint="done"
                required
                placeholder={t('auth.enterPassword')}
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
                {t('auth.signingIn')}
              </>
            ) : (
              t('auth.login')
            )}
          </Button>
        </form>

        <div className="mt-5 flex flex-col items-center gap-1.5 text-center">
          {passwordResetEnabled ? (
            <button
              type="button"
              onClick={() => navigate('/forgot-password')}
              className="border-0 bg-transparent p-1 text-[12.5px] text-muted-foreground transition-colors hover:text-foreground"
            >
              忘记密码？
            </button>
          ) : null}
          <button
            type="button"
            onClick={() => navigate('/register', { replace: true })}
            className="border-0 bg-transparent p-1 text-[13px] text-muted-foreground transition-colors hover:text-foreground"
          >
            {t('auth.noAccount')}{' '}
            <span className="font-medium text-(--accent-text)">{t('auth.createAccount')}</span>
          </button>
        </div>
      </div>
    </main>
  );
}
