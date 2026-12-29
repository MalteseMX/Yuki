import { ApiError, Radii } from '@yuki/core';
import { useEffect, useState, useSyncExternalStore, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import {
  getDisplayApiBaseUrl,
  subscribeApiBaseUrl,
  yukiApi,
} from '@/adapters/api.ts';
import { GlassModal, MODAL_INNER_RADIUS } from '@/components/glass/glass-modal.tsx';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { GlassInput, GroupedInputRow } from '@/components/ui/glass-input.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

function formatServerDisplay(url: string): string {
  return url.replace(/^https?:\/\//i, '');
}

export function LoginPage() {
  const { t } = useAppTranslation();
  const { login, completeMfaLogin } = useAuth();
  const navigate = useNavigate();

  const [identifier, setIdentifier] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const serverUrl = useSyncExternalStore(
    subscribeApiBaseUrl,
    getDisplayApiBaseUrl,
    getDisplayApiBaseUrl,
  );

  const [oauthProviders, setOauthProviders] = useState<string[]>([]);
  const [oauthBusy, setOauthBusy] = useState<string | null>(null);

  const [mfaToken, setMfaToken] = useState<string | null>(null);
  const [mfaCode, setMfaCode] = useState('');
  const [mfaError, setMfaError] = useState('');
  const [mfaSubmitting, setMfaSubmitting] = useState(false);

  const [resetOpen, setResetOpen] = useState(false);
  const [resetStep, setResetStep] = useState<'request' | 'confirm'>('request');
  const [resetEmail, setResetEmail] = useState('');
  const [resetCode, setResetCode] = useState('');
  const [resetPassword, setResetPassword] = useState('');
  const [resetError, setResetError] = useState('');
  const [resetBusy, setResetBusy] = useState(false);

  useEffect(() => {
    let active = true;
    yukiApi
      .listOAuthProviders()
      .then((res) => {
        if (active) setOauthProviders(res.providers ?? []);
      })
      .catch(() => {
        if (active) setOauthProviders([]);
      });
    return () => {
      active = false;
    };
  }, [serverUrl]);

  const handleLogin = async (e?: FormEvent) => {
    e?.preventDefault();
    const idTrim = identifier.trim();
    if (!idTrim || !password) {
      setErrorMsg(t('auth.loginMissing'));
      return;
    }
    setErrorMsg('');
    setSubmitting(true);
    try {
      const res = await login(idTrim, password);
      if (res.mfaRequired && res.mfaToken) {
        setMfaToken(res.mfaToken);
        setMfaCode('');
        setMfaError('');
      } else {
        navigate('/chats', { replace: true });
      }
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('auth.loginFailed'));
    } finally {
      setSubmitting(false);
    }
  };

  const handleVerifyMfa = async (e: FormEvent) => {
    e.preventDefault();
    if (!mfaToken) return;
    const trimmed = mfaCode.trim();
    if (!trimmed) {
      setMfaError(t('auth.mfaCodeRequired'));
      return;
    }
    setMfaError('');
    setMfaSubmitting(true);
    try {
      await completeMfaLogin(mfaToken, trimmed);
      setMfaToken(null);
      setMfaCode('');
      navigate('/chats', { replace: true });
    } catch (err) {
      setMfaError(err instanceof ApiError ? err.message : t('auth.mfaInvalid'));
    } finally {
      setMfaSubmitting(false);
    }
  };

  const handleOAuthLogin = async (provider: string) => {
    if (oauthBusy) return;
    setErrorMsg('');
    setOauthBusy(provider);
    try {
      const isDesktop = Boolean(window.yukiDesktop);
      const redirectUri = isDesktop
        ? 'yuki://auth/oauth-callback'
        : `${window.location.origin}/auth/oauth-callback`;
      const { authorizeUrl } = await yukiApi.startOAuthLogin(provider, redirectUri);
      if (isDesktop && window.yukiDesktop) {
        await window.yukiDesktop.openExternal(authorizeUrl);
        setOauthBusy(null);
      } else {
        window.location.assign(authorizeUrl);
      }
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('auth.oauthFailed'));
      setOauthBusy(null);
    }
  };

  const openResetModal = () => {
    setResetStep('request');
    setResetEmail(identifier.includes('@') ? identifier.trim() : '');
    setResetCode('');
    setResetPassword('');
    setResetError('');
    setResetOpen(true);
  };

  const handleSendResetCode = async (e: FormEvent) => {
    e.preventDefault();
    const emailTrim = resetEmail.trim();
    if (!emailTrim) {
      setResetError(t('error.email'));
      return;
    }
    setResetError('');
    setResetBusy(true);
    try {
      await yukiApi.forgotPassword(emailTrim);
      setResetStep('confirm');
      toast.success(t('auth.resetCodeSent'));
    } catch (err) {
      setResetError(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setResetBusy(false);
    }
  };

  const handleConfirmResetPassword = async (e: FormEvent) => {
    e.preventDefault();
    const emailTrim = resetEmail.trim();
    const codeTrim = resetCode.trim();
    if (!codeTrim) {
      setResetError(t('auth.resetCodeRequired'));
      return;
    }
    if (resetPassword.length < 6) {
      setResetError(t('error.passwordLength'));
      return;
    }
    setResetError('');
    setResetBusy(true);
    try {
      await yukiApi.resetPassword(emailTrim, codeTrim, resetPassword);
      setResetOpen(false);
      setIdentifier(emailTrim);
      setPassword('');
      toast.success(t('auth.resetSuccess'));
    } catch (err) {
      setResetError(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setResetBusy(false);
    }
  };

  const providerLabel = (provider: string) => {
    if (provider === 'github') return t('auth.continueGithub');
    if (provider === 'linuxdo') return t('auth.continueLinuxdo');
    return provider;
  };

  return (
    <div className="yuki-standalone-page relative flex min-h-dvh flex-col bg-[var(--canvas-base)]">
      <FloatingTopBar
        right={
          <FloatingNavCircle
            onClick={() => setMenuOpen(true)}
            ariaLabel={t('auth.serverAddress')}
            size={42}
          >
            <AppIcon name="more" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
      />

      <main className="flex flex-1 flex-col items-center justify-center px-5 pt-14 pb-8">
        <div className="mb-5 flex flex-col items-center gap-2.5">
          <img
            src="/icon.png"
            alt="Yuki"
            className="size-[56px] rounded-[15px] object-cover"
          />
          <h1 className="text-[22px] font-bold tracking-[-0.4px] text-[var(--text-primary)]">
            Yuki
          </h1>
        </div>

        <form onSubmit={(e) => void handleLogin(e)} className="flex w-full max-w-[360px] flex-col gap-3">
          <BentoCard padding={0} radius={Radii.card}>
            <GroupedInputRow
              label={t('auth.account')}
              icon="mail"
              placeholder={t('auth.usernameOrEmail')}
              autoComplete="username"
              autoCapitalize="none"
              autoCorrect="off"
              value={identifier}
              onChangeText={setIdentifier}
            />
            <GroupedInputRow
              label={t('auth.password')}
              icon="lock"
              type={showPassword ? 'text' : 'password'}
              placeholder={t('auth.enterPassword')}
              autoComplete="current-password"
              value={password}
              onChangeText={setPassword}
              onSubmitEditing={() => void handleLogin()}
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

          <div className="-mt-1 flex justify-end">
            <button
              type="button"
              onClick={openResetModal}
              className="yuki-pressable bg-transparent border-0 text-[12.5px] font-semibold text-[var(--accent)]"
            >
              {t('auth.forgotPassword')}
            </button>
          </div>

          {errorMsg ? (
            <p role="alert" className="text-center text-[12px] text-[var(--danger)]">
              {errorMsg}
            </p>
          ) : null}

          <button
            type="submit"
            disabled={submitting}
            className="yuki-pressable flex h-[42px] w-full items-center justify-center border-0 text-[14px] font-semibold text-white disabled:opacity-50"
            style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
          >
            {submitting ? t('auth.signingIn') : t('auth.login')}
          </button>

          {oauthProviders.length > 0 ? (
            <div className="mt-1 flex flex-col gap-3">
              <div className="flex items-center gap-2.5">
                <div className="h-px flex-1 bg-[var(--fill-subtle)]" />
                <span className="text-[11.5px] text-[var(--text-tertiary)]">
                  {t('auth.orContinueWith')}
                </span>
                <div className="h-px flex-1 bg-[var(--fill-subtle)]" />
              </div>

              <div className="flex flex-col gap-2.5">
                {oauthProviders.map((provider) => (
                  <button
                    key={provider}
                    type="button"
                    disabled={oauthBusy !== null}
                    onClick={() => void handleOAuthLogin(provider)}
                    className="yuki-pressable flex h-[46px] w-full items-center justify-center gap-2 border-0 bg-[var(--card-surface)] text-[13.5px] font-semibold text-[var(--text-primary)] disabled:opacity-50"
                    style={{ borderRadius: Radii.control }}
                  >
                    <AppIcon
                      name={provider === 'github' ? 'code' : 'globe'}
                      size={18}
                      color="var(--text-primary)"
                    />
                    <span>
                      {oauthBusy === provider ? t('auth.signingIn') : providerLabel(provider)}
                    </span>
                  </button>
                ))}
              </div>
            </div>
          ) : null}
        </form>

        <button
          type="button"
          onClick={() => navigate('/register', { replace: true })}
          className="yuki-pressable mt-[22px] bg-transparent border-0 p-2 text-[13px] text-[var(--text-secondary)]"
        >
          {t('auth.noAccount')}{' '}
          <span className="font-semibold text-[var(--accent)]">{t('auth.createAccount')}</span>
        </button>
      </main>

      {/* MFA Modal */}
      <GlassModal
        visible={mfaToken !== null}
        onClose={() => {
          if (!mfaSubmitting) setMfaToken(null);
        }}
        dismissible={!mfaSubmitting}
        position="bottom"
        ariaLabel={t('auth.mfaTitle')}
      >
        <form onSubmit={(e) => void handleVerifyMfa(e)} className="flex flex-col gap-3.5">
          <h2 className="text-center text-[15.5px] font-bold text-[var(--text-primary)]">
            {t('auth.mfaTitle')}
          </h2>
          <p className="text-center text-[12.5px] leading-[18px] text-[var(--text-secondary)]">
            {t('auth.mfaDesc')}
          </p>
          <GlassInput
            label={t('auth.mfaCodeLabel')}
            value={mfaCode}
            onChangeText={setMfaCode}
            placeholder={t('auth.mfaCodePlaceholder')}
            autoComplete="one-time-code"
            inputMode="numeric"
            autoFocus
          />
          {mfaError ? (
            <p className="text-center text-[12px] text-[var(--danger)]">{mfaError}</p>
          ) : null}
          <button
            type="submit"
            disabled={mfaSubmitting}
            className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[14px] font-semibold text-white disabled:opacity-50"
            style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
          >
            {mfaSubmitting ? t('auth.signingIn') : t('common.confirm')}
          </button>
        </form>
      </GlassModal>

      {/* Forgot / Reset Password Modal */}
      <GlassModal
        visible={resetOpen}
        onClose={() => {
          if (!resetBusy) setResetOpen(false);
        }}
        dismissible={!resetBusy}
        position="bottom"
        ariaLabel={t('auth.forgotPasswordTitle')}
      >
        {resetStep === 'request' ? (
          <form onSubmit={(e) => void handleSendResetCode(e)} className="flex flex-col gap-3.5">
            <h2 className="text-center text-[15.5px] font-bold text-[var(--text-primary)]">
              {t('auth.forgotPasswordTitle')}
            </h2>
            <p className="text-center text-[12.5px] leading-[18px] text-[var(--text-secondary)]">
              {t('auth.forgotPasswordHint')}
            </p>
            <GlassInput
              label={t('auth.email')}
              type="email"
              value={resetEmail}
              onChangeText={setResetEmail}
              placeholder={t('auth.email')}
              autoComplete="email"
              autoFocus
            />
            {resetError ? (
              <p className="text-center text-[12px] text-[var(--danger)]">{resetError}</p>
            ) : null}
            <button
              type="submit"
              disabled={resetBusy}
              className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[14px] font-semibold text-white disabled:opacity-50"
              style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
            >
              {resetBusy ? t('error.processing') : t('auth.sendResetCode')}
            </button>
          </form>
        ) : (
          <form
            onSubmit={(e) => void handleConfirmResetPassword(e)}
            className="flex flex-col gap-3.5"
          >
            <h2 className="text-center text-[15.5px] font-bold text-[var(--text-primary)]">
              {t('auth.forgotPasswordTitle')}
            </h2>
            <p className="text-center text-[12.5px] leading-[18px] text-[var(--text-secondary)]">
              {t('auth.resetCodeSentHint', { email: resetEmail })}
            </p>
            <GlassInput
              label={t('auth.verificationCode')}
              value={resetCode}
              onChangeText={setResetCode}
              placeholder="123456"
              autoComplete="one-time-code"
              inputMode="numeric"
              autoFocus
            />
            <GlassInput
              label={t('security.newPassword')}
              type="password"
              value={resetPassword}
              onChangeText={setResetPassword}
              placeholder={t('auth.passwordHint')}
              autoComplete="new-password"
            />
            {resetError ? (
              <p className="text-center text-[12px] text-[var(--danger)]">{resetError}</p>
            ) : null}
            <button
              type="submit"
              disabled={resetBusy}
              className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[14px] font-semibold text-white disabled:opacity-50"
              style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
            >
              {resetBusy ? t('error.processing') : t('auth.resetPasswordSubmit')}
            </button>
          </form>
        )}
      </GlassModal>

      {/* Top-right '...' Action Sheet -> Server Config */}
      <GlassModal
        visible={menuOpen}
        onClose={() => setMenuOpen(false)}
        position="bottom"
        ariaLabel={t('auth.serverAddress')}
      >
        <div className="flex flex-col gap-2.5">
          <button
            type="button"
            onClick={() => {
              setMenuOpen(false);
              navigate('/server');
            }}
            className="yuki-pressable flex min-h-[54px] w-full items-center gap-3 bg-transparent border-0 px-1 py-2 text-left"
          >
            <div
              className="flex size-[34px] shrink-0 items-center justify-center"
              style={{
                borderRadius: MODAL_INNER_RADIUS,
                backgroundColor: 'var(--accent-soft)',
              }}
            >
              <AppIcon name="globe" size={18} color="var(--accent)" />
            </div>
            <div className="min-w-0 flex-1">
              <p className="text-[13.5px] font-semibold text-[var(--text-primary)]">
                {t('auth.serverAddress')}
              </p>
              <p className="truncate text-[11.5px] text-[var(--text-secondary)]">
                {formatServerDisplay(serverUrl)}
              </p>
            </div>
            <AppIcon name="chevron-right" size={18} color="var(--text-tertiary)" />
          </button>

          <button
            type="button"
            onClick={() => setMenuOpen(false)}
            className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[13.5px] font-semibold text-[var(--text-primary)]"
            style={{
              borderRadius: MODAL_INNER_RADIUS,
              backgroundColor: 'var(--fill-subtle)',
            }}
          >
            {t('common.cancel')}
          </button>
        </div>
      </GlassModal>
    </div>
  );
}
