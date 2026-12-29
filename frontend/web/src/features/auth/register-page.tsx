import { ApiError, Radii } from '@yuki/core';
import { useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { BentoCard } from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { GroupedInputRow } from '@/components/ui/glass-input.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export function RegisterPage() {
  const { t } = useAppTranslation();
  const { register } = useAuth();
  const navigate = useNavigate();

  const [email, setEmail] = useState('');
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const handleRegister = async (e?: FormEvent) => {
    e?.preventDefault();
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
    if (password.length < 6) {
      setErrorMsg(t('error.passwordLength'));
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
      });
      navigate('/onboarding', { replace: true });
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('auth.registrationFailed'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <main className="yuki-standalone-page relative flex min-h-dvh flex-col items-center justify-center bg-[var(--canvas-base)] px-5 pt-14 pb-8">
      <div className="yuki-window-drag absolute inset-x-0 top-0 h-[48px]" aria-hidden="true" />
      <div className="mb-5 text-center">
        <h1 className="text-[20px] font-bold tracking-[-0.4px] text-[var(--text-primary)]">
          {t('auth.createAccount')}
        </h1>
      </div>

      <form
        onSubmit={(e) => void handleRegister(e)}
        className="flex w-full max-w-[360px] flex-col gap-3.5"
      >
        <BentoCard padding={0} radius={Radii.card}>
          <GroupedInputRow
            label={t('auth.email')}
            icon="mail"
            type="email"
            placeholder="name@example.com"
            autoComplete="email"
            autoCapitalize="none"
            autoCorrect="off"
            value={email}
            onChangeText={setEmail}
          />
          <GroupedInputRow
            label={t('auth.username')}
            icon="person"
            placeholder={t('auth.usernameHint')}
            autoComplete="username"
            autoCapitalize="none"
            autoCorrect="off"
            value={username}
            onChangeText={setUsername}
          />
          <GroupedInputRow
            label={t('auth.nickname')}
            icon="sparkles"
            placeholder={t('auth.nicknameHint')}
            value={displayName}
            onChangeText={setDisplayName}
          />
          <GroupedInputRow
            label={t('auth.password')}
            icon="lock"
            type={showPassword ? 'text' : 'password'}
            placeholder={t('auth.passwordHint')}
            autoComplete="new-password"
            value={password}
            onChangeText={setPassword}
            onSubmitEditing={() => void handleRegister()}
            isLast
            rightAccessory={
              <button
                type="button"
                onClick={() => setShowPassword((prev) => !prev)}
                aria-label={showPassword ? t('auth.hidePassword') : t('auth.showPassword')}
                aria-pressed={showPassword}
                className="yuki-pressable yuki-touch-target flex size-8 items-center justify-center rounded-full bg-transparent border-0"
              >
                <AppIcon
                  name={showPassword ? 'eye-off' : 'eye'}
                  size={18}
                  color="var(--text-tertiary)"
                />
              </button>
            }
          />
        </BentoCard>

        {errorMsg ? (
          <p role="alert" className="text-center text-[12px] text-[var(--danger)]">
            {errorMsg}
          </p>
        ) : null}

        <button
          type="submit"
          disabled={submitting}
          className="yuki-pressable flex h-[50px] w-full items-center justify-center border-0 text-[14px] font-semibold text-white disabled:opacity-50"
          style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
        >
          {submitting ? t('auth.signingUp') : t('auth.join')}
        </button>
      </form>

      <button
        type="button"
        onClick={() => navigate('/login', { replace: true })}
        className="yuki-pressable mt-5 bg-transparent border-0 p-2 text-[13px] text-[var(--text-secondary)]"
      >
        {t('auth.hasAccount')}{' '}
        <span className="font-semibold text-[var(--accent)]">{t('auth.backToLogin')}</span>
      </button>
    </main>
  );
}
