import {
  ApiError,
  concentric,
  Radii,
  type OAuthIdentity,
  type TotpSetupResult,
  type UserSessionItem,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import {
  GlassConfirmModal,
  GlassModal,
  MODAL_INNER_RADIUS,
} from '@/components/glass/glass-modal.tsx';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { GlassInput } from '@/components/ui/glass-input.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

const GROUP_PAD_H = 14;
const ICON_RADIUS = concentric(Radii.card, GROUP_PAD_H);

/**
 * 1:1 Web mirror of frontend/app/src/app/security/index.tsx
 */
export function SecurityPage() {
  const { t, locale } = useAppTranslation();
  const { palette } = useAppTheme();
  const navigate = useNavigate();
  const { user, refreshUser, deleteAccount } = useAuth();

  const [loading, setLoading] = useState(true);
  const [sessions, setSessions] = useState<UserSessionItem[]>([]);
  const [identities, setIdentities] = useState<OAuthIdentity[]>([]);
  const [enabledProviders, setEnabledProviders] = useState<string[]>([]);

  const [verifyOpen, setVerifyOpen] = useState(false);
  const [verifyCode, setVerifyCode] = useState('');
  const [verifyBusy, setVerifyBusy] = useState(false);
  const [resendBusy, setResendBusy] = useState(false);

  const [pwdOpen, setPwdOpen] = useState(false);
  const [currentPwd, setCurrentPwd] = useState('');
  const [newPwd, setNewPwd] = useState('');
  const [confirmPwd, setConfirmPwd] = useState('');
  const [pwdError, setPwdError] = useState('');
  const [pwdBusy, setPwdBusy] = useState(false);

  const [totpSetup, setTotpSetup] = useState<TotpSetupResult | null>(null);
  const [totpCode, setTotpCode] = useState('');
  const [totpError, setTotpError] = useState('');
  const [totpBusy, setTotpBusy] = useState(false);
  const [recoveryCodes, setRecoveryCodes] = useState<string[] | null>(null);
  const [disableTotpOpen, setDisableTotpOpen] = useState(false);
  const [disableTotpPwd, setDisableTotpPwd] = useState('');
  const [disableTotpCode, setDisableTotpCode] = useState('');

  const [oauthBusy, setOauthBusy] = useState<string | null>(null);
  const [unlinkProvider, setUnlinkProvider] = useState<string | null>(null);

  const [kickSession, setKickSession] = useState<UserSessionItem | null>(null);
  const [kickOthersOpen, setKickOthersOpen] = useState(false);
  const [sessionBusy, setSessionBusy] = useState(false);

  const [deleteOpen, setDeleteOpen] = useState(false);
  const [deletePwd, setDeletePwd] = useState('');
  const [deleteTotp, setDeleteTotp] = useState('');
  const [deleteConfirmText, setDeleteConfirmText] = useState('');
  const [deleteError, setDeleteError] = useState('');
  const [deleteBusy, setDeleteBusy] = useState(false);

  const loadData = useCallback(async () => {
    try {
      const [sessRes, idRes, provRes] = await Promise.all([
        yukiApi.listSessions(),
        yukiApi.listOAuthIdentities(),
        yukiApi.listOAuthProviders().catch(() => ({ providers: [] })),
        refreshUser(),
      ]);
      setSessions(sessRes.items ?? []);
      setIdentities(idRes.items ?? []);
      setEnabledProviders(provRes.providers ?? []);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('error.requestFailed'));
    } finally {
      setLoading(false);
    }
  }, [refreshUser, t]);

  useEffect(() => {
    let active = true;
    Promise.all([
      yukiApi.listSessions(),
      yukiApi.listOAuthIdentities(),
      yukiApi.listOAuthProviders().catch(() => ({ providers: [] })),
      refreshUser(),
    ])
      .then(([sessRes, idRes, provRes]) => {
        if (!active) return;
        setSessions(sessRes.items ?? []);
        setIdentities(idRes.items ?? []);
        setEnabledProviders(provRes.providers ?? []);
      })
      .catch((err) => {
        if (active) toast.error(err instanceof ApiError ? err.message : t('error.requestFailed'));
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [refreshUser, t]);

  const handleResendVerification = async () => {
    setResendBusy(true);
    try {
      await yukiApi.resendVerificationEmail();
      toast.success(t('security.verifyCodeSent'));
      setVerifyCode('');
      setVerifyOpen(true);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setResendBusy(false);
    }
  };

  const handleVerifyEmail = async () => {
    const code = verifyCode.trim();
    if (!code) return;
    setVerifyBusy(true);
    try {
      await yukiApi.verifyEmail(code);
      await refreshUser();
      setVerifyOpen(false);
      toast.success(t('security.emailVerifiedSuccess'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setVerifyBusy(false);
    }
  };

  const handleChangePassword = async () => {
    if (newPwd.length < 6) {
      setPwdError(t('error.passwordLength'));
      return;
    }
    if (newPwd !== confirmPwd) {
      setPwdError(t('security.passwordMismatch'));
      return;
    }
    setPwdError('');
    setPwdBusy(true);
    try {
      await yukiApi.changePassword(currentPwd, newPwd);
      setPwdOpen(false);
      setCurrentPwd('');
      setNewPwd('');
      setConfirmPwd('');
      await refreshUser();
      toast.success(t('security.passwordChanged'));
    } catch (err) {
      setPwdError(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setPwdBusy(false);
    }
  };

  const handleStartTotpSetup = async () => {
    setTotpBusy(true);
    setTotpError('');
    try {
      const setup = await yukiApi.setupTotp();
      setTotpSetup(setup);
      setTotpCode('');
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setTotpBusy(false);
    }
  };

  const handleEnableTotp = async () => {
    const code = totpCode.trim();
    if (!code) {
      setTotpError(t('auth.mfaCodeRequired'));
      return;
    }
    setTotpError('');
    setTotpBusy(true);
    try {
      const res = await yukiApi.enableTotp(code);
      setTotpSetup(null);
      setTotpCode('');
      setRecoveryCodes(res.recoveryCodes ?? []);
      await refreshUser();
      toast.success(t('security.totpEnabledSuccess'));
    } catch (err) {
      setTotpError(err instanceof ApiError ? err.message : t('auth.mfaInvalid'));
    } finally {
      setTotpBusy(false);
    }
  };

  const handleDisableTotp = async () => {
    setTotpError('');
    setTotpBusy(true);
    try {
      await yukiApi.disableTotp(disableTotpPwd, disableTotpCode.trim());
      setDisableTotpOpen(false);
      setDisableTotpPwd('');
      setDisableTotpCode('');
      await refreshUser();
      toast.success(t('security.totpDisabledSuccess'));
    } catch (err) {
      setTotpError(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setTotpBusy(false);
    }
  };

  const handleBindOAuth = async (provider: string) => {
    if (oauthBusy) return;
    setOauthBusy(provider);
    try {
      const redirectUri = `${window.location.origin}/auth/oauth-callback`;
      const { authorizeUrl } = await yukiApi.startBindOAuth(provider, redirectUri);
      window.location.assign(authorizeUrl);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
      setOauthBusy(null);
    }
  };

  const handleUnlinkOAuth = async () => {
    if (!unlinkProvider) return;
    setOauthBusy(unlinkProvider);
    try {
      await yukiApi.unlinkOAuthIdentity(unlinkProvider);
      setUnlinkProvider(null);
      await loadData();
      toast.success(t('security.oauthUnlinkSuccess'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setOauthBusy(null);
    }
  };

  const handleKickSession = async () => {
    if (!kickSession) return;
    setSessionBusy(true);
    try {
      await yukiApi.revokeSession(kickSession.id);
      setKickSession(null);
      await loadData();
      toast.success(t('security.sessionRevoked'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setSessionBusy(false);
    }
  };

  const handleKickOtherSessions = async () => {
    setSessionBusy(true);
    try {
      await yukiApi.revokeOtherSessions();
      setKickOthersOpen(false);
      await loadData();
      toast.success(t('security.otherSessionsRevoked'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setSessionBusy(false);
    }
  };

  const handleDeleteAccount = async () => {
    if (deleteConfirmText.trim() !== 'DELETE') {
      setDeleteError(t('security.deleteTypeConfirm'));
      return;
    }
    setDeleteError('');
    setDeleteBusy(true);
    try {
      await deleteAccount({
        password: deletePwd || undefined,
        totpCode: deleteTotp.trim() || undefined,
        confirmation: 'DELETE',
      });
      setDeleteOpen(false);
      navigate('/login', { replace: true });
    } catch (err) {
      setDeleteError(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setDeleteBusy(false);
    }
  };

  const providersToShow = Array.from(
    new Set([...enabledProviders, ...identities.map((i) => i.provider), 'github', 'linuxdo']),
  );
  const otherSessionsCount = sessions.filter((s) => !s.isCurrent).length;

  const formatTime = (iso: string) => {
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return iso;
    return d.toLocaleString(locale, {
      month: 'short',
      day: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    });
  };

  return (
    <div className="relative flex h-full flex-col bg-[var(--canvas-base)]">
      <FloatingTopBar
        left={
          <FloatingNavCircle onClick={() => navigate(-1)} ariaLabel={t('common.back')} size={44}>
            <AppIcon name="back" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
        center={t('security.title')}
      />

      {loading ? (
        <div className="flex flex-1 items-center justify-center">
          <Loader2 className="size-6 animate-spin text-[var(--accent)]" />
        </div>
      ) : (
        <div className="yuki-scroll yuki-scroll-with-topbar min-h-0 flex-1 overflow-y-auto px-4 pt-[calc(72px+env(safe-area-inset-top,0px))] pb-9">
          <div className="mx-auto flex w-full max-w-[560px] flex-col gap-4">
            {/* Credentials Group */}
            <BentoCard padding={0} radius={Radii.card} contentClassName="py-1">
              {/* Email verification */}
              <div
                className="flex min-h-[54px] items-center gap-3"
                style={{ paddingInline: GROUP_PAD_H }}
              >
                <div
                  className="flex size-[30px] shrink-0 items-center justify-center"
                  style={{ backgroundColor: palette.accentFill, borderRadius: ICON_RADIUS }}
                >
                  <AppIcon name="mail" size={17} color="#FFFFFF" />
                </div>
                <div className="min-w-0 flex-1">
                  <p className="text-[13.5px] font-medium text-[var(--text-primary)]">
                    {t('auth.email')}
                  </p>
                  <p className="truncate text-[11.5px] text-[var(--text-secondary)]">
                    {user?.email}
                  </p>
                </div>
                {user?.emailVerified ? (
                  <span className="rounded-full bg-[var(--success-soft)] px-2.5 py-1 text-[11.5px] font-semibold text-[var(--success)]">
                    {t('security.verified')}
                  </span>
                ) : (
                  <button
                    type="button"
                    disabled={resendBusy}
                    onClick={() => void handleResendVerification()}
                    className="yuki-pressable rounded-full border-0 bg-[var(--accent-soft)] px-3 py-1.5 text-[11.5px] font-semibold text-[var(--accent)]"
                  >
                    {t('security.resendCode')}
                  </button>
                )}
              </div>

              {/* Password */}
              <button
                type="button"
                onClick={() => {
                  setCurrentPwd('');
                  setNewPwd('');
                  setConfirmPwd('');
                  setPwdError('');
                  setPwdOpen(true);
                }}
                className="yuki-pressable flex min-h-[54px] w-full items-center gap-3 border-0 bg-transparent text-left"
                style={{ paddingInline: GROUP_PAD_H }}
              >
                <div
                  className="flex size-[30px] shrink-0 items-center justify-center"
                  style={{ backgroundColor: palette.warningFill, borderRadius: ICON_RADIUS }}
                >
                  <AppIcon name="key" size={17} color="#FFFFFF" />
                </div>
                <span className="flex-1 text-[13.5px] font-medium text-[var(--text-primary)]">
                  {t('security.changePassword')}
                </span>
                <AppIcon name="chevron-right" size={17} color="var(--text-tertiary)" />
              </button>

              {/* TOTP 2FA */}
              <button
                type="button"
                disabled={totpBusy}
                onClick={() => {
                  if (user?.totpEnabled) {
                    setDisableTotpPwd('');
                    setDisableTotpCode('');
                    setTotpError('');
                    setDisableTotpOpen(true);
                  } else {
                    void handleStartTotpSetup();
                  }
                }}
                className="yuki-pressable flex min-h-[54px] w-full items-center gap-3 border-0 bg-transparent text-left"
                style={{ paddingInline: GROUP_PAD_H }}
              >
                <div
                  className="flex size-[30px] shrink-0 items-center justify-center"
                  style={{ backgroundColor: palette.successFill, borderRadius: ICON_RADIUS }}
                >
                  <AppIcon name="lock" size={17} color="#FFFFFF" />
                </div>
                <span className="flex-1 text-[13.5px] font-medium text-[var(--text-primary)]">
                  {t('security.totpTitle')}
                </span>
                <span
                  className="text-[12.5px] font-semibold"
                  style={{ color: user?.totpEnabled ? 'var(--success)' : 'var(--text-secondary)' }}
                >
                  {user?.totpEnabled ? t('security.totpOn') : t('security.totpOff')}
                </span>
                <AppIcon name="chevron-right" size={17} color="var(--text-tertiary)" />
              </button>
            </BentoCard>

            {/* OAuth Identities */}
            <div className="flex flex-col gap-2">
              <p className="ml-3.5 text-[12px] font-semibold text-[var(--text-secondary)]">
                {t('security.linkedAccounts')}
              </p>
              <BentoCard padding={0} radius={Radii.card} contentClassName="py-1">
                {providersToShow.map((provider) => {
                  const bound = identities.find((i) => i.provider === provider);
                  return (
                    <div
                      key={provider}
                      className="flex min-h-[54px] items-center gap-3"
                      style={{ paddingInline: GROUP_PAD_H }}
                    >
                      <div
                        className="flex size-[30px] shrink-0 items-center justify-center"
                        style={{ backgroundColor: palette.purpleFill, borderRadius: ICON_RADIUS }}
                      >
                        <AppIcon
                          name={provider === 'github' ? 'code' : 'globe'}
                          size={17}
                          color="#FFFFFF"
                        />
                      </div>
                      <div className="min-w-0 flex-1">
                        <p className="text-[13.5px] font-medium capitalize text-[var(--text-primary)]">
                          {provider}
                        </p>
                        {bound?.providerUsername ? (
                          <p className="truncate text-[11.5px] text-[var(--text-secondary)]">
                            @{bound.providerUsername}
                          </p>
                        ) : null}
                      </div>
                      {bound ? (
                        <button
                          type="button"
                          disabled={oauthBusy !== null}
                          onClick={() => setUnlinkProvider(provider)}
                          className="yuki-pressable rounded-full border-0 bg-[var(--danger-soft)] px-3 py-1.5 text-[11.5px] font-semibold text-[var(--danger)]"
                        >
                          {t('security.unlink')}
                        </button>
                      ) : (
                        <button
                          type="button"
                          disabled={oauthBusy !== null}
                          onClick={() => void handleBindOAuth(provider)}
                          className="yuki-pressable rounded-full border-0 bg-[var(--accent-soft)] px-3 py-1.5 text-[11.5px] font-semibold text-[var(--accent)]"
                        >
                          {t('security.link')}
                        </button>
                      )}
                    </div>
                  );
                })}
              </BentoCard>
            </div>

            {/* Active Sessions */}
            <div className="flex flex-col gap-2">
              <div className="flex items-center justify-between px-3.5">
                <span className="text-[12px] font-semibold text-[var(--text-secondary)]">
                  {t('security.sessions')}
                </span>
                {otherSessionsCount > 0 ? (
                  <button
                    type="button"
                    onClick={() => setKickOthersOpen(true)}
                    className="yuki-pressable border-0 bg-transparent text-[12px] font-semibold text-[var(--danger)]"
                  >
                    {t('security.revokeOtherSessions')}
                  </button>
                ) : null}
              </div>
              <BentoCard padding={0} radius={Radii.card} contentClassName="py-1">
                {sessions.map((s) => (
                  <div
                    key={s.id}
                    className="flex min-h-[58px] items-center gap-3"
                    style={{ paddingInline: GROUP_PAD_H }}
                  >
                    <div
                      className="flex size-[30px] shrink-0 items-center justify-center"
                      style={{
                        backgroundColor: s.isCurrent ? palette.accentFill : palette.fillSubtle,
                        borderRadius: ICON_RADIUS,
                      }}
                    >
                      <AppIcon
                        name="phone"
                        size={16}
                        color={s.isCurrent ? '#FFFFFF' : palette.textSecondary}
                      />
                    </div>
                    <div className="min-w-0 flex-1">
                      <div className="flex items-center gap-2">
                        <span className="truncate text-[13.5px] font-semibold text-[var(--text-primary)]">
                          {s.deviceName || s.platform}
                        </span>
                        {s.isCurrent ? (
                          <span className="rounded-full bg-[var(--accent-soft)] px-2 py-0.5 text-[11px] font-semibold text-[var(--accent)]">
                            {t('security.currentDevice')}
                          </span>
                        ) : null}
                      </div>
                      <p className="tabular-nums text-[11.5px] text-[var(--text-secondary)]">
                        {s.platform} · {formatTime(s.lastSeenAt)}
                      </p>
                    </div>
                    {!s.isCurrent ? (
                      <button
                        type="button"
                        onClick={() => setKickSession(s)}
                        className="yuki-pressable rounded-full border-0 bg-[var(--danger-soft)] px-3 py-1.5 text-[11.5px] font-semibold text-[var(--danger)]"
                      >
                        {t('security.kickDevice')}
                      </button>
                    ) : null}
                  </div>
                ))}
              </BentoCard>
            </div>

            {/* Danger Zone: Delete Account */}
            <BentoCard
              padding={0}
              radius={Radii.card}
              onClick={() => {
                setDeletePwd('');
                setDeleteTotp('');
                setDeleteConfirmText('');
                setDeleteError('');
                setDeleteOpen(true);
              }}
            >
              <div className="flex h-[52px] items-center justify-center gap-2">
                <AppIcon name="trash" size={17} color="var(--danger)" />
                <span className="text-[13.5px] font-semibold text-[var(--danger)]">
                  {t('security.deleteAccount')}
                </span>
              </div>
            </BentoCard>
          </div>
        </div>
      )}

      {/* Email Verification Modal */}
      <GlassModal
        visible={verifyOpen}
        onClose={() => setVerifyOpen(false)}
        position="bottom"
        ariaLabel={t('security.emailVerification')}
      >
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void handleVerifyEmail();
          }}
          className="flex flex-col gap-3.5"
        >
          <h2 className="text-center text-[15.5px] font-bold text-[var(--text-primary)]">
            {t('security.emailVerification')}
          </h2>
          <GlassInput
            label={t('auth.verificationCode')}
            value={verifyCode}
            onChangeText={setVerifyCode}
            placeholder="123456"
            autoComplete="one-time-code"
            inputMode="numeric"
          />
          <button
            type="submit"
            disabled={verifyBusy}
            className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[13.5px] font-semibold text-white disabled:opacity-50"
            style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
          >
            {verifyBusy ? t('error.processing') : t('common.confirm')}
          </button>
        </form>
      </GlassModal>

      {/* Change Password Modal */}
      <GlassModal
        visible={pwdOpen}
        onClose={() => setPwdOpen(false)}
        position="bottom"
        ariaLabel={t('security.changePassword')}
      >
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void handleChangePassword();
          }}
          className="flex flex-col gap-3.5"
        >
          <h2 className="text-center text-[15.5px] font-bold text-[var(--text-primary)]">
            {t('security.changePassword')}
          </h2>
          {user?.hasPassword !== false ? (
            <GlassInput
              label={t('security.currentPassword')}
              type="password"
              autoComplete="current-password"
              value={currentPwd}
              onChangeText={setCurrentPwd}
            />
          ) : null}
          <GlassInput
            label={t('security.newPassword')}
            type="password"
            autoComplete="new-password"
            value={newPwd}
            onChangeText={setNewPwd}
          />
          <GlassInput
            label={t('security.confirmPassword')}
            type="password"
            autoComplete="new-password"
            value={confirmPwd}
            onChangeText={setConfirmPwd}
          />
          {pwdError ? (
            <p role="alert" className="text-center text-[12px] text-[var(--danger)]">{pwdError}</p>
          ) : null}
          <button
            type="submit"
            disabled={pwdBusy}
            className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[13.5px] font-semibold text-white disabled:opacity-50"
            style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
          >
            {pwdBusy ? t('common.saving') : t('common.save')}
          </button>
        </form>
      </GlassModal>

      {/* TOTP Setup Modal */}
      <GlassModal
        visible={totpSetup !== null}
        onClose={() => !totpBusy && setTotpSetup(null)}
        position="bottom"
        ariaLabel={t('security.setupTotpTitle')}
      >
        {totpSetup ? (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void handleEnableTotp();
            }}
            className="flex flex-col gap-3.5"
          >
            <h2 className="text-center text-[15.5px] font-bold text-[var(--text-primary)]">
              {t('security.setupTotpTitle')}
            </h2>
            <p className="text-center text-[12px] text-[var(--text-secondary)]">
              {t('security.setupTotpDesc')}
            </p>
            <div className="flex items-center justify-between gap-2 rounded-[12px] bg-[var(--fill-secondary)] px-3 py-2.5">
              <code className="truncate font-mono text-[12px] font-semibold text-[var(--text-primary)]">
                {totpSetup.secret}
              </code>
              <button
                type="button"
                onClick={() => {
                  void navigator.clipboard?.writeText(totpSetup.secret);
                  toast.success(t('chat.copied'));
                }}
                className="yuki-pressable shrink-0 rounded-full border-0 bg-[var(--accent-soft)] px-2.5 py-1 text-[11.5px] font-semibold text-[var(--accent)]"
              >
                {t('chat.copy')}
              </button>
            </div>
            <GlassInput
              label={t('auth.mfaCodeLabel')}
              value={totpCode}
              onChangeText={setTotpCode}
              placeholder="123456"
              autoComplete="one-time-code"
              inputMode="numeric"
            />
            {totpError ? (
              <p role="alert" className="text-center text-[12px] text-[var(--danger)]">{totpError}</p>
            ) : null}
            <button
              type="submit"
              disabled={totpBusy}
              className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[13.5px] font-semibold text-white disabled:opacity-50"
              style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
            >
              {totpBusy ? t('error.processing') : t('security.enableTotp')}
            </button>
          </form>
        ) : null}
      </GlassModal>

      {/* Recovery Codes Modal */}
      <GlassModal
        visible={recoveryCodes !== null}
        onClose={() => setRecoveryCodes(null)}
        position="center"
        ariaLabel={t('security.recoveryCodesTitle')}
      >
        {recoveryCodes ? (
          <div className="flex flex-col gap-3">
            <h2 className="text-center text-[15.5px] font-bold text-[var(--text-primary)]">
              {t('security.recoveryCodesTitle')}
            </h2>
            <p className="text-center text-[12px] text-[var(--text-secondary)]">
              {t('security.recoveryCodesDesc')}
            </p>
            <div className="grid grid-cols-2 gap-1.5 rounded-[12px] bg-[var(--fill-secondary)] p-3 font-mono text-[12px] font-semibold text-[var(--text-primary)]">
              {recoveryCodes.map((c) => (
                <span key={c} className="text-center">
                  {c}
                </span>
              ))}
            </div>
            <button
              type="button"
              onClick={() => {
                void navigator.clipboard?.writeText(recoveryCodes.join('\n'));
                toast.success(t('chat.copied'));
              }}
              className="yuki-pressable flex h-[44px] w-full items-center justify-center border-0 text-[13px] font-semibold text-white"
              style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
            >
              {t('chat.copy')}
            </button>
          </div>
        ) : null}
      </GlassModal>

      {/* Disable TOTP Modal */}
      <GlassModal
        visible={disableTotpOpen}
        onClose={() => !totpBusy && setDisableTotpOpen(false)}
        position="bottom"
        ariaLabel={t('security.disableTotp')}
      >
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void handleDisableTotp();
          }}
          className="flex flex-col gap-3.5"
        >
          <h2 className="text-center text-[15.5px] font-bold text-[var(--text-primary)]">
            {t('security.disableTotp')}
          </h2>
          <GlassInput
            label={t('auth.password')}
            type="password"
            autoComplete="current-password"
            value={disableTotpPwd}
            onChangeText={setDisableTotpPwd}
          />
          <GlassInput
            label={t('auth.mfaCodeLabel')}
            value={disableTotpCode}
            onChangeText={setDisableTotpCode}
            placeholder="123456"
            autoComplete="one-time-code"
            inputMode="numeric"
          />
          {totpError ? (
            <p role="alert" className="text-center text-[12px] text-[var(--danger)]">{totpError}</p>
          ) : null}
          <button
            type="submit"
            disabled={totpBusy}
            className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[13.5px] font-semibold text-white disabled:opacity-50"
            style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--danger-fill)' }}
          >
            {totpBusy ? t('error.processing') : t('security.disableTotp')}
          </button>
        </form>
      </GlassModal>

      {/* Delete Account Modal */}
      <GlassModal
        visible={deleteOpen}
        onClose={() => !deleteBusy && setDeleteOpen(false)}
        position="bottom"
        ariaLabel={t('security.deleteAccount')}
      >
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void handleDeleteAccount();
          }}
          className="flex flex-col gap-3.5"
        >
          <h2 className="text-center text-[15.5px] font-bold text-[var(--danger)]">
            {t('security.deleteAccount')}
          </h2>
          <p className="text-center text-[12px] text-[var(--text-secondary)]">
            {t('security.deleteAccountWarning')}
          </p>
          {user?.hasPassword !== false ? (
            <GlassInput
              label={t('auth.password')}
              type="password"
              autoComplete="current-password"
              value={deletePwd}
              onChangeText={setDeletePwd}
            />
          ) : null}
          {user?.totpEnabled ? (
            <GlassInput
              label={t('auth.mfaCodeLabel')}
              value={deleteTotp}
              onChangeText={setDeleteTotp}
              autoComplete="one-time-code"
              inputMode="numeric"
            />
          ) : null}
          <GlassInput
            label={t('security.deleteTypeConfirm')}
            placeholder="DELETE"
            value={deleteConfirmText}
            onChangeText={setDeleteConfirmText}
          />
          {deleteError ? (
            <p role="alert" className="text-center text-[12px] text-[var(--danger)]">{deleteError}</p>
          ) : null}
          <button
            type="submit"
            disabled={deleteBusy}
            className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[13.5px] font-semibold text-white disabled:opacity-50"
            style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--danger-fill)' }}
          >
            {deleteBusy ? t('error.processing') : t('security.deleteAccount')}
          </button>
        </form>
      </GlassModal>

      <GlassConfirmModal
        visible={unlinkProvider !== null}
        title={t('security.unlinkTitle')}
        message={t('security.unlinkMessage', { provider: unlinkProvider ?? '' })}
        confirmText={t('security.unlink')}
        loading={oauthBusy !== null}
        onConfirm={() => void handleUnlinkOAuth()}
        onCancel={() => setUnlinkProvider(null)}
      />

      <GlassConfirmModal
        visible={kickSession !== null}
        title={t('security.kickDevice')}
        message={t('security.kickDeviceMessage', {
          device: kickSession?.deviceName || kickSession?.platform || '',
        })}
        confirmText={t('security.kickDevice')}
        loading={sessionBusy}
        onConfirm={() => void handleKickSession()}
        onCancel={() => setKickSession(null)}
      />

      <GlassConfirmModal
        visible={kickOthersOpen}
        title={t('security.revokeOtherSessions')}
        message={t('security.revokeOtherSessionsMessage')}
        confirmText={t('security.revokeOtherSessions')}
        loading={sessionBusy}
        onConfirm={() => void handleKickOtherSessions()}
        onCancel={() => setKickOthersOpen(false)}
      />
    </div>
  );
}
