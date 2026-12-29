import { ApiError, Radii } from '@yuki/core';
import { useState, useSyncExternalStore, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { getDisplayApiBaseUrl, subscribeApiBaseUrl } from '@/adapters/api.ts';
import { GlassModal, MODAL_INNER_RADIUS } from '@/components/glass/glass-modal.tsx';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { GroupedInputRow } from '@/components/ui/glass-input.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

function formatServerDisplay(url: string): string {
  return url.replace(/^https?:\/\//i, '');
}

export function LoginPage() {
  const { t } = useAppTranslation();
  const { login } = useAuth();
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
      await login(idTrim, password);
      navigate('/chats', { replace: true });
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('auth.loginFailed'));
    } finally {
      setSubmitting(false);
    }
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
                  className="yuki-pressable yuki-touch-target flex size-8 items-center justify-center rounded-full border-0 bg-transparent"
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
            className="yuki-pressable flex h-[42px] w-full items-center justify-center border-0 text-[14px] font-semibold text-white disabled:opacity-50"
            style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
          >
            {submitting ? t('auth.signingIn') : t('auth.login')}
          </button>
        </form>

        <button
          type="button"
          onClick={() => navigate('/register', { replace: true })}
          className="yuki-pressable mt-[22px] border-0 bg-transparent p-2 text-[13px] text-[var(--text-secondary)]"
        >
          {t('auth.noAccount')}{' '}
          <span className="font-semibold text-[var(--accent)]">{t('auth.createAccount')}</span>
        </button>
      </main>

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
            className="yuki-pressable flex min-h-[54px] w-full items-center gap-3 border-0 bg-transparent px-1 py-2 text-left"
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
              <p className="text-[14px] font-semibold text-[var(--text-primary)]">
                {t('auth.serverAddress')}
              </p>
              <p className="truncate text-[12px] text-[var(--text-secondary)]">
                {formatServerDisplay(serverUrl)}
              </p>
            </div>
            <AppIcon name="chevron-right" size={18} color="var(--text-tertiary)" />
          </button>

          <button
            type="button"
            onClick={() => setMenuOpen(false)}
            className="yuki-pressable flex h-[44px] w-full items-center justify-center border-0 bg-[var(--fill-subtle)] text-[14px] font-semibold text-[var(--text-primary)]"
            style={{ borderRadius: MODAL_INNER_RADIUS }}
          >
            {t('common.cancel')}
          </button>
        </div>
      </GlassModal>
    </div>
  );
}
