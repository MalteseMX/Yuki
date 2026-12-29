import { useRouter } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';
import {
  ActivityIndicator,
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
import type { UserSessionItem } from '@/lib/types/api';
import { useAuth } from '@/stores/auth-store';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';

const GROUP_PAD_H = 14;

export default function AccountSecurityScreen() {
  const { t, locale } = useAppTranslation();
  const { palette } = useAppTheme();
  const insets = useSafeAreaInsets();
  const router = useRouter();
  const { user, refreshUser, deleteAccount } = useAuth();

  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [sessions, setSessions] = useState<UserSessionItem[]>([]);

  const [pwdOpen, setPwdOpen] = useState(false);
  const [currentPwd, setCurrentPwd] = useState('');
  const [newPwd, setNewPwd] = useState('');
  const [confirmPwd, setConfirmPwd] = useState('');
  const [pwdError, setPwdError] = useState('');
  const [pwdBusy, setPwdBusy] = useState(false);

  const [kickSession, setKickSession] = useState<UserSessionItem | null>(null);
  const [kickOthersOpen, setKickOthersOpen] = useState(false);
  const [sessionBusy, setSessionBusy] = useState(false);

  const [deleteOpen, setDeleteOpen] = useState(false);
  const [deletePwd, setDeletePwd] = useState('');
  const [deleteConfirmText, setDeleteConfirmText] = useState('');
  const [deleteError, setDeleteError] = useState('');
  const [deleteBusy, setDeleteBusy] = useState(false);

  const loadData = useCallback(
    async (isRefresh = false) => {
      if (isRefresh) setRefreshing(true);
      try {
        const [sessRes] = await Promise.all([yukiApi.listSessions(), refreshUser()]);
        setSessions(sessRes.items ?? []);
      } catch (err) {
        showAppToast(err instanceof ApiError ? err.message : t('error.requestFailed'), 'error');
      } finally {
        setLoading(false);
        setRefreshing(false);
      }
    },
    [refreshUser, t],
  );

  useEffect(() => {
    let active = true;
    Promise.all([yukiApi.listSessions(), refreshUser()])
      .then(([sessRes]) => {
        if (!active) return;
        setSessions(sessRes.items ?? []);
      })
      .catch((err) => {
        if (active) {
          showAppToast(err instanceof ApiError ? err.message : t('error.requestFailed'), 'error');
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [refreshUser, t]);

  const handleChangePassword = async () => {
    if (newPwd.length < 8) {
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
        {/* Credentials */}
        <View style={styles.groupBlock}>
          <Text style={[styles.groupLabel, { color: palette.textSecondary }]}>
            {t('security.credentials')}
          </Text>
          <BentoCard padding={0} radius={Radii.card} contentStyle={styles.groupCardInner}>
            <View style={styles.listRow}>
              <View style={[styles.iconBadge, { backgroundColor: palette.accentFill }]}>
                <AppIcon name="mail" size={16} color="#FFFFFF" />
              </View>
              <View style={styles.rowCol}>
                <Text style={[styles.rowTitle, { color: palette.text }]}>{t('auth.email')}</Text>
                <Text numberOfLines={1} style={[styles.rowSub, { color: palette.textSecondary }]}>
                  {user?.email || '—'}
                </Text>
              </View>
            </View>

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
                <View style={[styles.iconBadge, { backgroundColor: palette.warningFill }]}>
                  <AppIcon name="key" size={16} color="#FFFFFF" />
                </View>
                <View style={styles.rowCol}>
                  <Text style={[styles.rowTitle, { color: palette.text }]}>
                    {user?.hasPassword !== false
                      ? t('security.changePassword')
                      : t('security.setPassword')}
                  </Text>
                </View>
                <AppIcon name="chevron-right" size={17} color={palette.textTertiary} />
              </View>
            </JellyPressable>
          </BentoCard>
        </View>

        {/* Active Device Sessions */}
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
                      {
                        backgroundColor: sess.isCurrent
                          ? palette.accentFill
                          : palette.fillSecondary,
                      },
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

        {/* Danger Zone: Delete Account */}
        <View style={styles.groupBlock}>
          <Text style={[styles.groupLabel, { color: palette.danger }]}>
            {t('security.dangerZone')}
          </Text>
          <BentoCard
            padding={0}
            radius={Radii.card}
            onPress={() => {
              setDeletePwd('');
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
            {user?.hasPassword !== false
              ? t('security.changePassword')
              : t('security.setPassword')}
          </Text>
          {user?.hasPassword !== false ? (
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
          {user?.hasPassword !== false ? (
            <GlassInput
              label={t('auth.password')}
              value={deletePwd}
              onChangeText={setDeletePwd}
              placeholder={t('auth.enterPassword')}
              secureTextEntry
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
  errorText: {
    fontSize: 13,
    textAlign: 'center',
  },
});
