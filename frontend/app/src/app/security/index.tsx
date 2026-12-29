import * as Clipboard from 'expo-clipboard';
import { useRouter } from 'expo-router';
import * as WebBrowser from 'expo-web-browser';
import { useCallback, useEffect, useState } from 'react';
import {
  ActivityIndicator,
  Linking,
  RefreshControl,
  ScrollView,
  StyleSheet,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import {
  GlassConfirmModal,
  GlassModal,
  MODAL_INNER_RADIUS,
} from '@/components/glass/glass-modal';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { showAppToast } from '@/components/glass/toast-host';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { GlassInput } from '@/components/ui/glass-input';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { useAppTranslation } from '@/lib/i18n/provider';
import type { OAuthIdentity, TotpSetupResult, UserSessionItem } from '@/lib/types/api';
import { useAuth } from '@/stores/auth-store';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';

const GROUP_PAD_H = 14;
const OAUTH_REDIRECT_URI = 'yuki://auth/oauth-callback';

export default function AccountSecurityScreen() {
  const { t, locale } = useAppTranslation();
  const { palette } = useAppTheme();
  const insets = useSafeAreaInsets();
  const router = useRouter();
  const { user, refreshUser, deleteAccount } = useAuth();

  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [sessions, setSessions] = useState<UserSessionItem[]>([]);
  const [identities, setIdentities] = useState<OAuthIdentity[]>([]);
  const [enabledProviders, setEnabledProviders] = useState<string[]>([]);

  // Email verification modal
  const [verifyOpen, setVerifyOpen] = useState(false);
  const [verifyCode, setVerifyCode] = useState('');
  const [verifyBusy, setVerifyBusy] = useState(false);
  const [resendBusy, setResendBusy] = useState(false);

  // Change password modal
  const [pwdOpen, setPwdOpen] = useState(false);
  const [currentPwd, setCurrentPwd] = useState('');
  const [newPwd, setNewPwd] = useState('');
  const [confirmPwd, setConfirmPwd] = useState('');
  const [pwdError, setPwdError] = useState('');
  const [pwdBusy, setPwdBusy] = useState(false);

  // TOTP enable / disable modals
  const [totpSetup, setTotpSetup] = useState<TotpSetupResult | null>(null);
  const [totpCode, setTotpCode] = useState('');
  const [totpError, setTotpError] = useState('');
  const [totpBusy, setTotpBusy] = useState(false);
  const [recoveryCodes, setRecoveryCodes] = useState<string[] | null>(null);
  const [disableTotpOpen, setDisableTotpOpen] = useState(false);
  const [disableTotpPwd, setDisableTotpPwd] = useState('');
  const [disableTotpCode, setDisableTotpCode] = useState('');

  // OAuth bind / unlink state
  const [oauthBusy, setOauthBusy] = useState<string | null>(null);
  const [unlinkProvider, setUnlinkProvider] = useState<string | null>(null);

  // Session kick confirmations
  const [kickSession, setKickSession] = useState<UserSessionItem | null>(null);
  const [kickOthersOpen, setKickOthersOpen] = useState(false);
  const [sessionBusy, setSessionBusy] = useState(false);

  // Delete account modal
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [deletePwd, setDeletePwd] = useState('');
  const [deleteTotp, setDeleteTotp] = useState('');
  const [deleteConfirmText, setDeleteConfirmText] = useState('');
  const [deleteError, setDeleteError] = useState('');
  const [deleteBusy, setDeleteBusy] = useState(false);

  const loadData = useCallback(async (isRefresh = false) => {
    if (isRefresh) setRefreshing(true);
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
      showAppToast(err instanceof ApiError ? err.message : t('error.requestFailed'), 'error');
    } finally {
      setLoading(false);
      setRefreshing(false);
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
      .catch(() => undefined)
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [refreshUser]);

  const handleResendVerification = async () => {
    setResendBusy(true);
    try {
      await yukiApi.resendVerificationEmail();
      showAppToast(t('security.verifyCodeSent'), 'success');
      setVerifyCode('');
      setVerifyOpen(true);
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.actionFailed'), 'error');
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
      showAppToast(t('security.emailVerifiedSuccess'), 'success');
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.actionFailed'), 'error');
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
      showAppToast(t('security.passwordChanged'), 'success');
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
      showAppToast(err instanceof ApiError ? err.message : t('common.actionFailed'), 'error');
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
      showAppToast(t('security.totpEnabledSuccess'), 'success');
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
      showAppToast(t('security.totpDisabledSuccess'), 'success');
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
      const { authorizeUrl } = await yukiApi.startBindOAuth(provider, OAUTH_REDIRECT_URI);
      const res = await WebBrowser.openAuthSessionAsync(authorizeUrl, OAUTH_REDIRECT_URI);
      if (res.type === 'success') {
        await loadData(false);
        showAppToast(t('security.oauthBindSuccess'), 'success');
      }
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.actionFailed'), 'error');
    } finally {
      setOauthBusy(null);
    }
  };

  const handleUnlinkOAuth = async () => {
    if (!unlinkProvider) return;
    setOauthBusy(unlinkProvider);
    try {
      await yukiApi.unlinkOAuthIdentity(unlinkProvider);
      setUnlinkProvider(null);
      await loadData(false);
      showAppToast(t('security.oauthUnlinkSuccess'), 'success');
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.actionFailed'), 'error');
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
      await loadData(false);
      showAppToast(t('security.sessionRevoked'), 'success');
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.actionFailed'), 'error');
    } finally {
      setSessionBusy(false);
    }
  };

  const handleKickOtherSessions = async () => {
    setSessionBusy(true);
    try {
      await yukiApi.revokeOtherSessions();
      setKickOthersOpen(false);
      await loadData(false);
      showAppToast(t('security.otherSessionsRevoked'), 'success');
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.actionFailed'), 'error');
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
      router.replace('/(auth)/login');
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

  const topOverlay = (
    <View style={[styles.topBar, { paddingTop: insets.top + 8 }]} pointerEvents="box-none">
      <JellyPressable compact onPress={() => router.back()}>
        <LiquidGlassSurface
          variant="island"
          radius={Radii.pill}
          floating
          contentStyle={styles.navCircle}
        >
          <AppIcon name="back" size={20} color={palette.text} />
        </LiquidGlassSurface>
      </JellyPressable>

      <LiquidGlassSurface
        variant="island"
        radius={Radii.pill}
        floating
        contentStyle={styles.titlePill}
      >
        <Text style={[styles.titlePillText, { color: palette.text }]}>{t('security.title')}</Text>
      </LiquidGlassSurface>

      <View style={styles.navSpacer} />
    </View>
  );

  return (
    <GlassStage overlay={topOverlay}>
      <ScrollView
        contentContainerStyle={{
          paddingTop: insets.top + 68,
          paddingHorizontal: 16,
          paddingBottom: insets.bottom + 40,
          gap: 20,
        }}
        refreshControl={
          <RefreshControl
            refreshing={refreshing}
            onRefresh={() => void loadData(true)}
            tintColor={palette.accent}
          />
        }
      >
        {/* 1. Email & Password & 2FA */}
        <View style={styles.groupBlock}>
          <Text style={[styles.groupLabel, { color: palette.textSecondary }]}>
            {t('security.credentials')}
          </Text>
          <BentoCard padding={0} radius={Radii.card} contentStyle={styles.groupCardInner}>
            {/* Email verification */}
            <JellyPressable
              onPress={() => {
                if (!user?.emailVerified) {
                  setVerifyCode('');
                  setVerifyOpen(true);
                }
              }}
              disabled={Boolean(user?.emailVerified)}
            >
              <View style={styles.listRow}>
                <View
                  style={[
                    styles.iconBadge,
                    { backgroundColor: user?.emailVerified ? palette.successFill : palette.warningFill },
                  ]}
                >
                  <AppIcon name="mail" size={16} color="#FFFFFF" />
                </View>
                <View style={styles.rowCol}>
                  <Text style={[styles.rowTitle, { color: palette.text }]}>
                    {t('security.emailVerification')}
                  </Text>
                  <Text numberOfLines={1} style={[styles.rowSub, { color: palette.textSecondary }]}>
                    {user?.email || '—'}
                  </Text>
                </View>
                <Text
                  style={[
                    styles.rowStatus,
                    { color: user?.emailVerified ? palette.success : palette.warning },
                  ]}
                >
                  {user?.emailVerified ? t('security.verified') : t('security.unverified')}
                </Text>
                {!user?.emailVerified ? (
                  <AppIcon name="chevron-right" size={17} color={palette.textTertiary} />
                ) : null}
              </View>
            </JellyPressable>

            {/* Change Password */}
            <JellyPressable
              onPress={() => {
                setPwdError('');
                setCurrentPwd('');
                setNewPwd('');
                setConfirmPwd('');
                setPwdOpen(true);
              }}
            >
              <View style={styles.listRow}>
                <View style={[styles.iconBadge, { backgroundColor: palette.accentFill }]}>
                  <AppIcon name="key" size={16} color="#FFFFFF" />
                </View>
                <View style={styles.rowCol}>
                  <Text style={[styles.rowTitle, { color: palette.text }]}>
                    {user?.hasPassword ? t('security.changePassword') : t('security.setPassword')}
                  </Text>
                </View>
                <AppIcon name="chevron-right" size={17} color={palette.textTertiary} />
              </View>
            </JellyPressable>

            {/* TOTP 2FA */}
            <JellyPressable
              onPress={() => {
                if (user?.totpEnabled) {
                  setTotpError('');
                  setDisableTotpPwd('');
                  setDisableTotpCode('');
                  setDisableTotpOpen(true);
                } else {
                  void handleStartTotpSetup();
                }
              }}
              disabled={totpBusy}
            >
              <View style={styles.listRow}>
                <View
                  style={[
                    styles.iconBadge,
                    { backgroundColor: user?.totpEnabled ? palette.successFill : palette.purpleFill },
                  ]}
                >
                  <AppIcon name="lock" size={16} color="#FFFFFF" />
                </View>
                <View style={styles.rowCol}>
                  <Text style={[styles.rowTitle, { color: palette.text }]}>
                    {t('security.totpTitle')}
                  </Text>
                  <Text style={[styles.rowSub, { color: palette.textSecondary }]}>
                    {t('security.totpSubtitle')}
                  </Text>
                </View>
                <Text
                  style={[
                    styles.rowStatus,
                    { color: user?.totpEnabled ? palette.success : palette.textSecondary },
                  ]}
                >
                  {user?.totpEnabled ? t('security.totpOn') : t('security.totpOff')}
                </Text>
                <AppIcon name="chevron-right" size={17} color={palette.textTertiary} />
              </View>
            </JellyPressable>
          </BentoCard>
        </View>

        {/* 2. Linked OAuth2 Accounts */}
        <View style={styles.groupBlock}>
          <Text style={[styles.groupLabel, { color: palette.textSecondary }]}>
            {t('security.linkedAccounts')}
          </Text>
          <BentoCard padding={0} radius={Radii.card} contentStyle={styles.groupCardInner}>
            {providersToShow.map((provider) => {
              const linked = identities.find((item) => item.provider === provider);
              const configured = enabledProviders.includes(provider);
              const title = provider === 'github' ? 'GitHub' : provider === 'linuxdo' ? 'LinuxDo' : provider;
              return (
                <View key={provider} style={styles.listRow}>
                  <View
                    style={[
                      styles.iconBadge,
                      { backgroundColor: provider === 'github' ? '#24292F' : palette.accentFill },
                    ]}
                  >
                    <AppIcon name={provider === 'github' ? 'code' : 'globe'} size={16} color="#FFFFFF" />
                  </View>
                  <View style={styles.rowCol}>
                    <Text style={[styles.rowTitle, { color: palette.text }]}>{title}</Text>
                    <Text numberOfLines={1} style={[styles.rowSub, { color: palette.textSecondary }]}>
                      {linked
                        ? `@${linked.providerUsername || linked.providerUserId}`
                        : configured
                          ? t('security.notLinked')
                          : t('security.providerDisabled')}
                    </Text>
                  </View>
                  {linked ? (
                    <JellyPressable
                      compact
                      disabled={oauthBusy !== null}
                      onPress={() => setUnlinkProvider(provider)}
                    >
                      <View style={[styles.pillBtn, { backgroundColor: palette.fillSubtle }]}>
                        <Text style={[styles.pillBtnText, { color: palette.danger }]}>
                          {t('security.unlink')}
                        </Text>
                      </View>
                    </JellyPressable>
                  ) : configured ? (
                    <JellyPressable
                      compact
                      disabled={oauthBusy !== null}
                      onPress={() => void handleBindOAuth(provider)}
                    >
                      <View style={[styles.pillBtn, { backgroundColor: palette.accentSoft }]}>
                        <Text style={[styles.pillBtnText, { color: palette.accent }]}>
                          {oauthBusy === provider ? t('error.processing') : t('security.link')}
                        </Text>
                      </View>
                    </JellyPressable>
                  ) : null}
                </View>
              );
            })}
          </BentoCard>
        </View>

        {/* 3. Active Device Sessions */}
        <View style={styles.groupBlock}>
          <View style={styles.groupHeaderRow}>
            <Text style={[styles.groupLabel, { color: palette.textSecondary }]}>
              {t('security.sessions')}
            </Text>
            {otherSessionsCount > 0 ? (
              <JellyPressable compact onPress={() => setKickOthersOpen(true)}>
                <Text style={[styles.groupAction, { color: palette.danger }]}>
                  {t('security.revokeOtherSessions')}
                </Text>
              </JellyPressable>
            ) : null}
          </View>
          <BentoCard padding={0} radius={Radii.card} contentStyle={styles.groupCardInner}>
            {loading ? (
              <View style={styles.loadingRow}>
                <ActivityIndicator size="small" color={palette.accent} />
              </View>
            ) : (
              sessions.map((sess) => (
                <View key={sess.id} style={styles.listRow}>
                  <View
                    style={[
                      styles.iconBadge,
                      { backgroundColor: sess.isCurrent ? palette.successFill : palette.fillSecondary },
                    ]}
                  >
                    <AppIcon
                      name={sess.platform === 'web' ? 'globe' : 'phone'}
                      size={16}
                      color={sess.isCurrent ? '#FFFFFF' : palette.textSecondary}
                    />
                  </View>
                  <View style={styles.rowCol}>
                    <View style={styles.sessionNameRow}>
                      <Text numberOfLines={1} style={[styles.rowTitle, { color: palette.text }]}>
                        {sess.deviceName || sess.deviceId}
                      </Text>
                      {sess.isCurrent ? (
                        <View style={[styles.currentBadge, { backgroundColor: palette.accentSoft }]}>
                          <Text style={[styles.currentBadgeText, { color: palette.accent }]}>
                            {t('security.currentDevice')}
                          </Text>
                        </View>
                      ) : null}
                    </View>
                    <Text style={[styles.rowSub, { color: palette.textSecondary }]}>
                      {`${sess.platform.toUpperCase()} · ${formatTime(sess.lastSeenAt)}`}
                    </Text>
                  </View>
                  {!sess.isCurrent ? (
                    <JellyPressable compact onPress={() => setKickSession(sess)}>
                      <View style={[styles.pillBtn, { backgroundColor: palette.fillSubtle }]}>
                        <Text style={[styles.pillBtnText, { color: palette.danger }]}>
                          {t('security.kickDevice')}
                        </Text>
                      </View>
                    </JellyPressable>
                  ) : null}
                </View>
              ))
            )}
          </BentoCard>
        </View>

        {/* 4. Danger Zone: Delete Account */}
        <View style={styles.groupBlock}>
          <Text style={[styles.groupLabel, { color: palette.danger }]}>
            {t('security.dangerZone')}
          </Text>
          <BentoCard
            padding={0}
            radius={Radii.card}
            onPress={() => {
              setDeletePwd('');
              setDeleteTotp('');
              setDeleteConfirmText('');
              setDeleteError('');
              setDeleteOpen(true);
            }}
          >
            <View style={styles.dangerRow}>
              <AppIcon name="trash" size={17} color={palette.danger} />
              <Text style={[styles.dangerText, { color: palette.danger }]}>
                {t('security.deleteAccount')}
              </Text>
            </View>
          </BentoCard>
        </View>
      </ScrollView>

      {/* Email Verification Modal */}
      <GlassModal
        visible={verifyOpen}
        onClose={() => {
          if (!verifyBusy) setVerifyOpen(false);
        }}
        position="bottom"
      >
        <View style={styles.modalStack}>
          <Text style={[styles.modalTitle, { color: palette.text }]}>
            {t('security.emailVerification')}
          </Text>
          <Text style={[styles.modalDesc, { color: palette.textSecondary }]}>
            {t('security.verifyEmailDesc', { email: user?.email ?? '' })}
          </Text>
          <GlassInput
            label={t('auth.verificationCode')}
            value={verifyCode}
            onChangeText={setVerifyCode}
            placeholder="123456"
            keyboardType="number-pad"
          />
          <View style={styles.modalBtnRow}>
            <JellyPressable
              onPress={() => void handleResendVerification()}
              disabled={resendBusy}
              style={styles.flex1}
            >
              <View style={[styles.secondaryBtn, { backgroundColor: palette.fillSubtle }]}>
                <Text style={[styles.secondaryBtnText, { color: palette.text }]}>
                  {resendBusy ? t('error.processing') : t('security.resendCode')}
                </Text>
              </View>
            </JellyPressable>
            <JellyPressable
              onPress={() => void handleVerifyEmail()}
              disabled={verifyBusy || !verifyCode.trim()}
              haptic="medium"
              style={styles.flex1}
            >
              <View style={[styles.primaryBtn, { backgroundColor: palette.accentFill }]}>
                <Text style={styles.primaryBtnText}>
                  {verifyBusy ? t('error.processing') : t('common.confirm')}
                </Text>
              </View>
            </JellyPressable>
          </View>
        </View>
      </GlassModal>

      {/* Change Password Modal */}
      <GlassModal
        visible={pwdOpen}
        onClose={() => {
          if (!pwdBusy) setPwdOpen(false);
        }}
        position="bottom"
      >
        <View style={styles.modalStack}>
          <Text style={[styles.modalTitle, { color: palette.text }]}>
            {user?.hasPassword ? t('security.changePassword') : t('security.setPassword')}
          </Text>
          {user?.hasPassword ? (
            <GlassInput
              label={t('security.currentPassword')}
              value={currentPwd}
              onChangeText={setCurrentPwd}
              placeholder={t('auth.enterPassword')}
              secureTextEntry
            />
          ) : null}
          <GlassInput
            label={t('security.newPassword')}
            value={newPwd}
            onChangeText={setNewPwd}
            placeholder={t('auth.passwordHint')}
            secureTextEntry
          />
          <GlassInput
            label={t('security.confirmPassword')}
            value={confirmPwd}
            onChangeText={setConfirmPwd}
            placeholder={t('auth.passwordHint')}
            secureTextEntry
          />
          {pwdError ? (
            <Text style={[styles.errorText, { color: palette.danger }]}>{pwdError}</Text>
          ) : null}
          <JellyPressable
            onPress={() => void handleChangePassword()}
            disabled={pwdBusy}
            haptic="medium"
          >
            <View style={[styles.primaryBtn, { backgroundColor: palette.accentFill }]}>
              <Text style={styles.primaryBtnText}>
                {pwdBusy ? t('common.saving') : t('common.save')}
              </Text>
            </View>
          </JellyPressable>
        </View>
      </GlassModal>

      {/* Enable TOTP Modal */}
      <GlassModal
        visible={totpSetup !== null}
        onClose={() => {
          if (!totpBusy) setTotpSetup(null);
        }}
        position="bottom"
      >
        <View style={styles.modalStack}>
          <Text style={[styles.modalTitle, { color: palette.text }]}>
            {t('security.setupTotpTitle')}
          </Text>
          <Text style={[styles.modalDesc, { color: palette.textSecondary }]}>
            {t('security.setupTotpDesc')}
          </Text>
          {totpSetup ? (
            <View style={[styles.secretBox, { backgroundColor: palette.fillSubtle }]}>
              <Text selectable style={[styles.secretCode, { color: palette.text }]}>
                {totpSetup.secret}
              </Text>
              <View style={styles.secretActions}>
                <JellyPressable
                  compact
                  onPress={() => {
                    void Clipboard.setStringAsync(totpSetup.secret);
                    showAppToast(t('chat.copied'), 'success');
                  }}
                >
                  <View style={[styles.pillBtn, { backgroundColor: palette.accentSoft }]}>
                    <Text style={[styles.pillBtnText, { color: palette.accent }]}>
                      {t('security.copySecret')}
                    </Text>
                  </View>
                </JellyPressable>
                <JellyPressable
                  compact
                  onPress={() => {
                    Linking.openURL(totpSetup.otpAuthUri).catch(() => {
                      showAppToast(t('security.noAuthenticatorApp'), 'error');
                    });
                  }}
                >
                  <View style={[styles.pillBtn, { backgroundColor: palette.accentSoft }]}>
                    <Text style={[styles.pillBtnText, { color: palette.accent }]}>
                      {t('security.openAuthenticator')}
                    </Text>
                  </View>
                </JellyPressable>
              </View>
            </View>
          ) : null}
          <GlassInput
            label={t('auth.mfaCodeLabel')}
            value={totpCode}
            onChangeText={setTotpCode}
            placeholder="123456"
            keyboardType="number-pad"
          />
          {totpError ? (
            <Text style={[styles.errorText, { color: palette.danger }]}>{totpError}</Text>
          ) : null}
          <JellyPressable
            onPress={() => void handleEnableTotp()}
            disabled={totpBusy}
            haptic="medium"
          >
            <View style={[styles.primaryBtn, { backgroundColor: palette.accentFill }]}>
              <Text style={styles.primaryBtnText}>
                {totpBusy ? t('error.processing') : t('security.enableTotp')}
              </Text>
            </View>
          </JellyPressable>
        </View>
      </GlassModal>

      {/* Recovery Codes Display Modal */}
      <GlassModal
        visible={recoveryCodes !== null}
        onClose={() => setRecoveryCodes(null)}
        position="center"
      >
        <View style={styles.modalStack}>
          <Text style={[styles.modalTitle, { color: palette.text }]}>
            {t('security.recoveryCodesTitle')}
          </Text>
          <Text style={[styles.modalDesc, { color: palette.textSecondary }]}>
            {t('security.recoveryCodesDesc')}
          </Text>
          <View style={[styles.recoveryGrid, { backgroundColor: palette.fillSubtle }]}>
            {(recoveryCodes ?? []).map((code) => (
              <Text key={code} selectable style={[styles.recoveryCode, { color: palette.text }]}>
                {code}
              </Text>
            ))}
          </View>
          <View style={styles.modalBtnRow}>
            <JellyPressable
              style={styles.flex1}
              onPress={() => {
                void Clipboard.setStringAsync((recoveryCodes ?? []).join('\n'));
                showAppToast(t('chat.copied'), 'success');
              }}
            >
              <View style={[styles.secondaryBtn, { backgroundColor: palette.fillSubtle }]}>
                <Text style={[styles.secondaryBtnText, { color: palette.text }]}>
                  {t('chat.copy')}
                </Text>
              </View>
            </JellyPressable>
            <JellyPressable
              style={styles.flex1}
              onPress={() => setRecoveryCodes(null)}
              haptic="medium"
            >
              <View style={[styles.primaryBtn, { backgroundColor: palette.accentFill }]}>
                <Text style={styles.primaryBtnText}>{t('security.savedCodes')}</Text>
              </View>
            </JellyPressable>
          </View>
        </View>
      </GlassModal>

      {/* Disable TOTP Modal */}
      <GlassModal
        visible={disableTotpOpen}
        onClose={() => {
          if (!totpBusy) setDisableTotpOpen(false);
        }}
        position="bottom"
      >
        <View style={styles.modalStack}>
          <Text style={[styles.modalTitle, { color: palette.text }]}>
            {t('security.disableTotpTitle')}
          </Text>
          {user?.hasPassword ? (
            <GlassInput
              label={t('auth.password')}
              value={disableTotpPwd}
              onChangeText={setDisableTotpPwd}
              placeholder={t('auth.enterPassword')}
              secureTextEntry
            />
          ) : null}
          <GlassInput
            label={t('auth.mfaCodeLabel')}
            value={disableTotpCode}
            onChangeText={setDisableTotpCode}
            placeholder={t('auth.mfaCodePlaceholder')}
            autoCapitalize="characters"
          />
          {totpError ? (
            <Text style={[styles.errorText, { color: palette.danger }]}>{totpError}</Text>
          ) : null}
          <JellyPressable
            onPress={() => void handleDisableTotp()}
            disabled={totpBusy}
            haptic="medium"
          >
            <View style={[styles.primaryBtn, { backgroundColor: palette.dangerFill }]}>
              <Text style={styles.primaryBtnText}>
                {totpBusy ? t('error.processing') : t('security.disableTotp')}
              </Text>
            </View>
          </JellyPressable>
        </View>
      </GlassModal>

      {/* Delete Account Modal */}
      <GlassModal
        visible={deleteOpen}
        onClose={() => {
          if (!deleteBusy) setDeleteOpen(false);
        }}
        position="bottom"
      >
        <View style={styles.modalStack}>
          <Text style={[styles.modalTitle, { color: palette.danger }]}>
            {t('security.deleteAccount')}
          </Text>
          <Text style={[styles.modalDesc, { color: palette.textSecondary }]}>
            {t('security.deleteAccountWarning')}
          </Text>
          {user?.hasPassword ? (
            <GlassInput
              label={t('auth.password')}
              value={deletePwd}
              onChangeText={setDeletePwd}
              placeholder={t('auth.enterPassword')}
              secureTextEntry
            />
          ) : null}
          {user?.totpEnabled ? (
            <GlassInput
              label={t('auth.mfaCodeLabel')}
              value={deleteTotp}
              onChangeText={setDeleteTotp}
              placeholder={t('auth.mfaCodePlaceholder')}
              autoCapitalize="characters"
            />
          ) : null}
          <GlassInput
            label={t('security.deleteConfirmLabel')}
            value={deleteConfirmText}
            onChangeText={setDeleteConfirmText}
            placeholder="DELETE"
            autoCapitalize="characters"
            autoCorrect={false}
          />
          {deleteError ? (
            <Text style={[styles.errorText, { color: palette.danger }]}>{deleteError}</Text>
          ) : null}
          <JellyPressable
            onPress={() => void handleDeleteAccount()}
            disabled={deleteBusy}
            haptic="medium"
          >
            <View style={[styles.primaryBtn, { backgroundColor: palette.dangerFill }]}>
              <Text style={styles.primaryBtnText}>
                {deleteBusy ? t('error.processing') : t('security.deleteAccountConfirm')}
              </Text>
            </View>
          </JellyPressable>
        </View>
      </GlassModal>

      {/* Confirm Unlink OAuth */}
      <GlassConfirmModal
        visible={unlinkProvider !== null}
        title={t('security.unlinkTitle')}
        message={t('security.unlinkMessage', { provider: unlinkProvider ?? '' })}
        confirmText={t('security.unlink')}
        loading={oauthBusy !== null}
        onConfirm={() => void handleUnlinkOAuth()}
        onCancel={() => setUnlinkProvider(null)}
      />

      {/* Confirm Kick Single Device */}
      <GlassConfirmModal
        visible={kickSession !== null}
        title={t('security.kickDevice')}
        message={t('security.kickDeviceMessage', {
          device: kickSession?.deviceName || kickSession?.deviceId || '',
        })}
        confirmText={t('security.kickDevice')}
        loading={sessionBusy}
        onConfirm={() => void handleKickSession()}
        onCancel={() => setKickSession(null)}
      />

      {/* Confirm Kick All Other Devices */}
      <GlassConfirmModal
        visible={kickOthersOpen}
        title={t('security.revokeOtherSessions')}
        message={t('security.revokeOtherSessionsMessage')}
        confirmText={t('common.confirm')}
        loading={sessionBusy}
        onConfirm={() => void handleKickOtherSessions()}
        onCancel={() => setKickOthersOpen(false)}
      />
    </GlassStage>
  );
}

const styles = StyleSheet.create({
  topBar: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
  },
  navCircle: {
    width: 42,
    height: 42,
    alignItems: 'center',
    justifyContent: 'center',
  },
  navSpacer: {
    width: 42,
    height: 42,
  },
  titlePill: {
    height: 40,
    paddingHorizontal: 18,
    alignItems: 'center',
    justifyContent: 'center',
  },
  titlePillText: {
    fontSize: 15.5,
    fontWeight: '600',
  },
  groupBlock: {
    gap: 7,
  },
  groupHeaderRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingRight: 6,
  },
  groupLabel: {
    fontSize: 13,
    fontWeight: '600',
    marginLeft: 14,
  },
  groupAction: {
    fontSize: 13,
    fontWeight: '600',
  },
  groupCardInner: {
    paddingVertical: 4,
  },
  listRow: {
    flexDirection: 'row',
    alignItems: 'center',
    minHeight: 56,
    paddingHorizontal: GROUP_PAD_H,
    paddingVertical: 8,
    gap: 12,
  },
  iconBadge: {
    width: 30,
    height: 30,
    borderRadius: concentric(Radii.card, GROUP_PAD_H),
    alignItems: 'center',
    justifyContent: 'center',
  },
  rowCol: {
    flex: 1,
    gap: 2,
  },
  rowTitle: {
    fontSize: 15.5,
    fontWeight: '500',
  },
  rowSub: {
    fontSize: 12.5,
  },
  rowStatus: {
    fontSize: 13.5,
    fontWeight: '600',
  },
  sessionNameRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
  },
  currentBadge: {
    paddingHorizontal: 7,
    paddingVertical: 2,
    borderRadius: Radii.pill,
  },
  currentBadgeText: {
    fontSize: 11,
    fontWeight: '600',
  },
  pillBtn: {
    paddingHorizontal: 12,
    height: 30,
    borderRadius: Radii.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  pillBtnText: {
    fontSize: 12.5,
    fontWeight: '600',
  },
  loadingRow: {
    paddingVertical: 22,
    alignItems: 'center',
  },
  dangerRow: {
    height: 52,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
  },
  dangerText: {
    fontSize: 15.5,
    fontWeight: '600',
  },
  modalStack: {
    gap: 14,
  },
  modalTitle: {
    fontSize: 18,
    fontWeight: '700',
    textAlign: 'center',
  },
  modalDesc: {
    fontSize: 13.5,
    lineHeight: 20,
    textAlign: 'center',
  },
  modalBtnRow: {
    flexDirection: 'row',
    gap: 10,
  },
  flex1: {
    flex: 1,
  },
  primaryBtn: {
    height: 46,
    borderRadius: MODAL_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  primaryBtnText: {
    color: '#FFFFFF',
    fontSize: 15,
    fontWeight: '600',
  },
  secondaryBtn: {
    height: 46,
    borderRadius: MODAL_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  secondaryBtnText: {
    fontSize: 15,
    fontWeight: '600',
  },
  errorText: {
    fontSize: 13,
    textAlign: 'center',
  },
  secretBox: {
    borderRadius: MODAL_INNER_RADIUS,
    padding: 12,
    gap: 10,
    alignItems: 'center',
  },
  secretCode: {
    fontSize: 15,
    fontWeight: '700',
    letterSpacing: 1.5,
    textAlign: 'center',
  },
  secretActions: {
    flexDirection: 'row',
    gap: 8,
    flexWrap: 'wrap',
    justifyContent: 'center',
  },
  recoveryGrid: {
    borderRadius: MODAL_INNER_RADIUS,
    padding: 12,
    flexDirection: 'row',
    flexWrap: 'wrap',
    justifyContent: 'space-between',
    rowGap: 8,
  },
  recoveryCode: {
    width: '48%',
    fontSize: 14,
    fontWeight: '700',
    textAlign: 'center',
    letterSpacing: 0.8,
  },
});
