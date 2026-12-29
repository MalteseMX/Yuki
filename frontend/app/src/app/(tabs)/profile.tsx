import * as ImagePicker from 'expo-image-picker';
import { useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  Linking,
  Platform,
  ScrollView,
  StyleSheet,
  Switch,
  useWindowDimensions,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import { DOCK_RESERVED_HEIGHT } from '@/components/glass/floating-island-dock';
import {
  GlassConfirmModal,
  GlassModal,
  MODAL_INNER_RADIUS,
} from '@/components/glass/glass-modal';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { showAppToast } from '@/components/glass/toast-host';
import { AppIcon, type AppIconName } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { AvatarBadge } from '@/components/ui/avatar-badge';
import { GlassInput, SegmentedPills } from '@/components/ui/glass-input';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { getInterestCards, resolveInterestColors } from '@/lib/constants/interests';
import { formatUsdMicros } from '@/lib/formatters/chat';
import { hapticConfirm, hapticSegment, hapticSuccess, hapticToggle } from '@/lib/haptics';
import {
  disablePushNotifications,
  enablePushNotifications,
  getPushEnabledPreference,
} from '@/lib/notifications';
import { clearMediaDiskCache, getMediaCacheStats } from '@/lib/storage/media-cache';
import { formatByteSize } from '@/lib/storage/media-cache-utils';
import { useAuth } from '@/stores/auth-store';
import type { CreditAccount, InterestTopic } from '@/lib/types/api';
import { useChatAssistants } from '@/stores/chat-store';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii, Typography, YUKI_LAYOUT, type ThemePreference } from '@/theme/tokens';
import { APP_LANGUAGES, type AppLanguage } from '@/lib/i18n';
import {
  useAppTranslation,
  useLanguageSettings,
  type LanguagePreference,
} from '@/lib/i18n/provider';

const GROUP_PAD_H = 14;
const SEGMENT_OUTER_RADIUS = concentric(Radii.card, GROUP_PAD_H);

const LANGUAGE_OPTIONS: readonly LanguagePreference[] = [
  'system',
  ...(Object.keys(APP_LANGUAGES) as AppLanguage[]),
];

interface SettingsLinkRowProps {
  icon: AppIconName;
  badgeColor: string;
  title: string;
  value?: string;
  onPress: () => void;
  isLast?: boolean;
}

function SettingsLinkRow({
  icon,
  badgeColor,
  title,
  value,
  onPress,
}: Omit<SettingsLinkRowProps, 'isLast'>) {
  const { palette } = useAppTheme();

  return (
    <JellyPressable onPress={onPress}>
      <View style={styles.listRow}>
        <View style={[styles.iconBadge, { backgroundColor: badgeColor }]}>
          <AppIcon name={icon} size={17} color="#FFFFFF" />
        </View>
        <Text style={[styles.rowTitle, { color: palette.text }]}>
          {title}
        </Text>
        {value ? (
          <Text style={[styles.rowValue, { color: palette.textSecondary }]}>{value}</Text>
        ) : null}
        <AppIcon name="chevron-right" size={17} color={palette.textTertiary} />
      </View>
    </JellyPressable>
  );
}

export default function ProfileScreen() {
  const { t, locale } = useAppTranslation();
  const language = useLanguageSettings();
  const { palette, preference, setPreference } = useAppTheme();
  const insets = useSafeAreaInsets();
  const { width } = useWindowDimensions();
  const isRegular = width >= YUKI_LAYOUT.splitBreakpointPx;
  const router = useRouter();
  const { user, logout, updateProfile } = useAuth();
  const { assistants } = useChatAssistants();

  const [mcpEnabledCount, setMcpEnabledCount] = useState(0);
  const [activeSchedulesCount, setActiveSchedulesCount] = useState(0);
  const [creditAccount, setCreditAccount] = useState<CreditAccount | null>(null);
  const [pushEnabled, setPushEnabled] = useState(false);
  const [pushBusy, setPushBusy] = useState(false);
  const [languageOpen, setLanguageOpen] = useState(false);
  const [languageBusy, setLanguageBusy] = useState(false);
  const changingLanguage = useRef(false);

  const [editOpen, setEditOpen] = useState(false);
  const [displayName, setDisplayName] = useState(user?.displayName ?? '');
  const [avatarLocalUri, setAvatarLocalUri] = useState<string | null>(null);
  const [uploadingAvatar, setUploadingAvatar] = useState(false);
  const [savingProfile, setSavingProfile] = useState(false);

  const [remoteInterests, setRemoteInterests] = useState<InterestTopic[]>([]);
  const interestTopics = getInterestCards(remoteInterests, t);
  const [interestsOpen, setInterestsOpen] = useState(false);
  const [draftInterests, setDraftInterests] = useState<string[]>([]);
  const [savingInterests, setSavingInterests] = useState(false);
  const [proactiveBusy, setProactiveBusy] = useState(false);

  const [logoutOpen, setLogoutOpen] = useState(false);
  const [loggingOut, setLoggingOut] = useState(false);
  const [cacheBytes, setCacheBytes] = useState(0);
  const [clearCacheOpen, setClearCacheOpen] = useState(false);
  const [clearingCache, setClearingCache] = useState(false);

  const appearanceOptions: { value: ThemePreference; label: string }[] = [
    { value: 'system', label: t('common.system') },
    { value: 'light', label: t('profile.light') },
    { value: 'dark', label: t('profile.dark') },
  ];

  const openLanguageSettings = () => {
    setLanguageOpen(true);
  };

  const selectLanguage = async (next: LanguagePreference) => {
    if (changingLanguage.current) return;
    changingLanguage.current = true;
    setLanguageBusy(true);
    try {
      hapticSegment();
      await language.setPreference(next);
      setLanguageOpen(false);
      if (user) {
        void updateProfile({
          settings: {
            ...(user.settings ?? {}),
            locale: next === 'system' ? undefined : next,
          },
        }).catch(() => undefined);
      }
    } catch {
      showAppToast(t('profile.languageError'), 'error');
    } finally {
      changingLanguage.current = false;
      setLanguageBusy(false);
    }
  };

  useEffect(() => {
    getPushEnabledPreference()
      .then((enabled) => setPushEnabled(enabled))
      .catch(() => undefined);
    yukiApi
      .listInterests()
      .then((res) => {
        if (res.items?.length) {
          setRemoteInterests(res.items);
        }
      })
      .catch(() => undefined);
  }, []);

  useFocusEffect(
    useCallback(() => {
      let active = true;
      Promise.all([
        yukiApi.listMcpServers().catch(() => ({ items: [] })),
        yukiApi.listAllSchedules().catch(() => ({ items: [] })),
        yukiApi.getCreditAccount().catch(() => null),
        getMediaCacheStats().catch(() => ({ totalBytes: 0, fileCount: 0 })),
      ]).then(([mcpRes, schedRes, creditRes, cacheStats]) => {
        if (!active) return;
        setMcpEnabledCount((mcpRes.items ?? []).filter((s) => s.enabled).length);
        setActiveSchedulesCount((schedRes.items ?? []).filter((s) => s.enabled).length);
        if (creditRes) setCreditAccount(creditRes);
        setCacheBytes(cacheStats.totalBytes);
      });
      return () => {
        active = false;
      };
    }, []),
  );

  const handleTogglePush = async (next: boolean) => {
    if (pushBusy) return;
    hapticToggle(next);
    setPushBusy(true);
    try {
      if (next) {
        const result = await enablePushNotifications();
        setPushEnabled(result.granted);
        if (!result.granted) {
          showAppToast(t('profile.notificationsDenied'), 'error', 3600);
          if (Platform.OS !== 'web') {
            Linking.openSettings().catch(() => undefined);
          }
        }
      } else {
        await disablePushNotifications();
        setPushEnabled(false);
      }
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.actionFailed'), 'error');
    } finally {
      setPushBusy(false);
    }
  };

  const handlePickAvatar = async () => {
    if (uploadingAvatar) return;
    try {
      const res = await ImagePicker.launchImageLibraryAsync({
        mediaTypes: ['images'],
        allowsEditing: true,
        aspect: [1, 1],
        quality: 0.85,
      });
      if (res.canceled || !res.assets?.[0]) return;
      const asset = res.assets[0];
      setUploadingAvatar(true);
      const uploaded = await yukiApi.uploadMedia({
        uri: asset.uri,
        name: asset.fileName || `user-avatar-${Date.now()}.jpg`,
        mimeType: asset.mimeType || 'image/jpeg',
        webFile: asset.file,
      });
      await updateProfile({ avatarAssetId: uploaded.id });
      setAvatarLocalUri(asset.uri);
      hapticSuccess();
      showAppToast(t('profile.avatarUpdated'), 'success');
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('chat.attachmentFailed'), 'error');
    } finally {
      setUploadingAvatar(false);
    }
  };

  const handleSaveProfile = async () => {
    const trimmed = displayName.trim();
    if (!trimmed) return;
    setSavingProfile(true);
    try {
      await updateProfile({ displayName: trimmed });
      setEditOpen(false);
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.saveFailed'), 'error');
    } finally {
      setSavingProfile(false);
    }
  };

  const handleConfirmLogout = async () => {
    setLoggingOut(true);
    try {
      await logout();
      setLogoutOpen(false);
      router.replace('/(auth)/login');
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.actionFailed'), 'error');
    } finally {
      setLoggingOut(false);
    }
  };

  const handleConfirmClearCache = async () => {
    setClearingCache(true);
    try {
      await clearMediaDiskCache();
      const stats = await getMediaCacheStats().catch(() => ({ totalBytes: 0, fileCount: 0 }));
      setCacheBytes(stats.totalBytes);
      setClearCacheOpen(false);
      showAppToast(t('profile.cacheCleared'), 'success');
    } catch {
      showAppToast(t('common.actionFailed'), 'error');
    } finally {
      setClearingCache(false);
    }
  };

  const openEditProfile = () => {
    setDisplayName(user?.displayName ?? user?.username ?? '');
    setEditOpen(true);
  };

  const openInterestsModal = () => {
    setDraftInterests(user?.settings?.interests ?? []);
    setInterestsOpen(true);
  };

  const toggleDraftInterest = (topicId: string) => {
    hapticSegment();
    setDraftInterests((prev) =>
      prev.includes(topicId) ? prev.filter((item) => item !== topicId) : [...prev, topicId],
    );
  };

  const handleSaveInterests = async () => {
    if (savingInterests) return;
    hapticConfirm();
    setSavingInterests(true);
    try {
      await updateProfile({
        settings: {
          interests: draftInterests,
          onboardingCompleted: true,
        },
      });
      setInterestsOpen(false);
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.saveFailed'), 'error');
    } finally {
      setSavingInterests(false);
    }
  };

  const handleToggleProactive = async (next: boolean) => {
    if (proactiveBusy) return;
    hapticToggle(next);
    setProactiveBusy(true);
    try {
      await updateProfile({
        settings: {
          proactiveEnabled: next,
        },
      });
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.saveFailed'), 'error');
    } finally {
      setProactiveBusy(false);
    }
  };

  const selectedInterestsCount = user?.settings?.interests?.length ?? 0;
  const proactiveEnabled = user?.settings?.proactiveEnabled ?? true;

  const activeAssistantsCount = assistants.filter((a) => !a.archived).length;
  const userTitle = user?.displayName || user?.username || t('profile.defaultUser');
  const userHandle = [user?.username ? `@${user.username}` : '', user?.email || '']
    .filter(Boolean)
    .join(' · ');

  return (
    <ScrollView
      contentContainerStyle={{
        paddingTop: isRegular ? 16 : insets.top + 24,
        paddingHorizontal: 16,
        paddingBottom: isRegular
          ? Math.max(insets.bottom, 16) + 16
          : insets.bottom + DOCK_RESERVED_HEIGHT + 28,
        gap: 20,
      }}
    >
      {/* 纯画布个人头图区（无外框，居中展示，轻点头像更换头像） */}
      <View style={styles.heroSection}>
        <JellyPressable
          onPress={() => void handlePickAvatar()}
          disabled={uploadingAvatar}
          accessibilityLabel={t('profile.changeAvatar')}
        >
          <View style={styles.avatarWrap}>
            <AvatarBadge
              name={userTitle}
              seed={user?.id || 'me'}
              assetId={user?.avatarAssetId}
              imageUrl={avatarLocalUri}
              size={84}
            />
            <View style={[styles.avatarCameraBadge, { backgroundColor: palette.accentFill }]}>
              {uploadingAvatar ? (
                <ActivityIndicator size="small" color="#FFFFFF" />
              ) : (
                <AppIcon name="camera" size={14} color="#FFFFFF" />
              )}
            </View>
          </View>
        </JellyPressable>

        <Text numberOfLines={1} style={[styles.heroName, { color: palette.text }]}>
          {userTitle}
        </Text>

        {userHandle ? (
          <Text numberOfLines={1} style={[styles.heroSub, { color: palette.textSecondary }]}>
            {userHandle}
          </Text>
        ) : null}

        <JellyPressable compact onPress={openEditProfile} style={styles.editPillWrap}>
          <View style={[styles.editPill, { backgroundColor: palette.cardSurface }]}>
            <AppIcon name="edit" size={14} color={palette.accent} />
            <Text style={[styles.editPillText, { color: palette.accent }]}>{t('profile.edit')}</Text>
          </View>
        </JellyPressable>
      </View>

      {/* 分组 1：功能与扩展（无分割线纯留白分组列表） */}
      <View style={styles.groupBlock}>
        <Text style={[styles.groupLabel, { color: palette.textSecondary }]}>{t('profile.features')}</Text>
        <BentoCard padding={0} radius={Radii.card} contentStyle={styles.groupCardInner}>
          {creditAccount ? (
            <SettingsLinkRow
              icon="wallet"
              badgeColor={
                creditAccount.status === 'frozen' || creditAccount.availableUsdMicros <= 0
                  ? palette.dangerFill
                  : palette.successFill
              }
              title={t('profile.credits')}
              value={
                creditAccount.status === 'frozen'
                  ? t('profile.creditsFrozen')
                  : formatUsdMicros(creditAccount.availableUsdMicros)
              }
              onPress={() => router.push('/credits')}
            />
          ) : null}
          <SettingsLinkRow
            icon="extension"
            badgeColor={palette.purpleFill}
            title={t('profile.customMcp')}
            value={t('profile.mcpEnabled', { count: mcpEnabledCount })}
            onPress={() => router.push('/mcp')}
          />
          <SettingsLinkRow
            icon="clock"
            badgeColor={palette.warningFill}
            title={t('schedule.title')}
            value={t('profile.activeSchedules', { count: activeSchedulesCount })}
            onPress={() => router.replace('/(tabs)/schedules')}
          />
          <SettingsLinkRow
            icon="chat-filled"
            badgeColor={palette.accentFill}
            title={t('profile.assistants')}
            value={t('profile.assistantCount', { count: activeAssistantsCount })}
            onPress={() => router.replace('/(tabs)')}
          />
          <SettingsLinkRow
            icon="lock"
            badgeColor={palette.successFill}
            title={t('security.title')}
            value={user?.totpEnabled ? t('security.totpOn') : undefined}
            onPress={() => router.push('/security')}
          />
        </BentoCard>
      </View>

      {/* 分组 2：偏好设置 */}
      <View style={styles.groupBlock}>
        <Text style={[styles.groupLabel, { color: palette.textSecondary }]}>{t('profile.preferences')}</Text>
        <BentoCard padding={0} radius={Radii.card} contentStyle={styles.groupCardInner}>
          <SettingsLinkRow
            icon="sparkles"
            badgeColor={palette.accentFill}
            title={t('profile.interests')}
            value={selectedInterestsCount > 0 ? t('profile.selected', { count: selectedInterestsCount }) : t('profile.pickInterests')}
            onPress={openInterestsModal}
          />

          <View style={styles.listRow}>
            <View style={[styles.iconBadge, { backgroundColor: palette.purpleFill }]}>
              <AppIcon name="chat" size={17} color="#FFFFFF" />
            </View>
            <Text style={[styles.rowTitle, { color: palette.text }]}>{t('profile.proactive')}</Text>
            <Switch
              value={proactiveEnabled}
              disabled={proactiveBusy}
              onValueChange={(val) => void handleToggleProactive(val)}
              trackColor={{ false: palette.fillSubtle, true: palette.successFill }}
              thumbColor="#FFFFFF"
            />
          </View>

          <View style={styles.listRow}>
            <View style={[styles.iconBadge, { backgroundColor: palette.successFill }]}>
              <AppIcon name="bell" size={17} color="#FFFFFF" />
            </View>
            <Text style={[styles.rowTitle, { color: palette.text }]}>{t('profile.notifications')}</Text>
            <Switch
              value={pushEnabled}
              disabled={pushBusy}
              onValueChange={(val) => void handleTogglePush(val)}
              trackColor={{ false: palette.fillSubtle, true: palette.successFill }}
              thumbColor="#FFFFFF"
            />
          </View>

          <View style={styles.appearanceBlock}>
            <View style={styles.appearanceHeader}>
              <View style={[styles.iconBadge, { backgroundColor: palette.accentFill }]}>
                <AppIcon name="contrast" size={17} color="#FFFFFF" />
              </View>
              <Text style={[styles.rowTitle, { color: palette.text }]}>{t('profile.appearance')}</Text>
            </View>
            <SegmentedPills
              options={appearanceOptions}
              value={preference}
              onChange={setPreference}
              outerRadius={SEGMENT_OUTER_RADIUS}
            />
          </View>
          <SettingsLinkRow
            icon="globe"
            badgeColor={palette.accentFill}
            title={t('profile.language')}
            value={
              language.preference === 'system'
                ? t('common.system')
                : APP_LANGUAGES[locale]
            }
            onPress={openLanguageSettings}
          />
          <SettingsLinkRow
            icon="document"
            badgeColor={palette.warningFill}
            title={t('profile.storageCache')}
            value={formatByteSize(cacheBytes)}
            onPress={() => setClearCacheOpen(true)}
          />
        </BentoCard>
      </View>

      {/* 分组 3：账户操作 */}
      <BentoCard padding={0} radius={Radii.card} onPress={() => setLogoutOpen(true)}>
        <View style={styles.logoutRow}>
          <Text style={[styles.logoutText, { color: palette.danger }]}>{t('profile.logout')}</Text>
        </View>
      </BentoCard>

      <GlassModal
        visible={languageOpen}
        onClose={() => {
          if (!languageBusy) setLanguageOpen(false);
        }}
        position="bottom"
      >
        <Text style={[styles.modalTitle, { color: palette.text }]}>{t('profile.language')}</Text>
        <ScrollView style={styles.languageScroll} showsVerticalScrollIndicator={false}>
          {LANGUAGE_OPTIONS.map((option) => {
            const selected = language.preference === option;
            return (
              <JellyPressable
                key={option}
                accessibilityRole="radio"
                accessibilityState={{ checked: selected, disabled: languageBusy }}
                disabled={languageBusy}
                onPress={() => void selectLanguage(option)}
              >
                <View style={styles.listRow}>
                  <Text style={[styles.rowTitle, { color: palette.text }]}>
                    {option === 'system' ? t('common.system') : APP_LANGUAGES[option]}
                  </Text>
                  {selected ? <AppIcon name="check" color={palette.accent} size={20} /> : null}
                </View>
              </JellyPressable>
            );
          })}
        </ScrollView>
      </GlassModal>

      <GlassModal
        visible={editOpen}
        onClose={() => setEditOpen(false)}
        position="bottom"
      >
        <View style={styles.modalStack}>
          <Text style={[styles.modalTitle, { color: palette.text }]}>{t('profile.edit')}</Text>
          <View style={styles.modalAvatarCenter}>
            <JellyPressable
              onPress={() => void handlePickAvatar()}
              disabled={uploadingAvatar}
              accessibilityLabel={t('profile.changeAvatar')}
            >
              <View style={styles.avatarWrap}>
                <AvatarBadge
                  name={displayName.trim() || userTitle}
                  seed={user?.id || 'me'}
                  assetId={user?.avatarAssetId}
                  imageUrl={avatarLocalUri}
                  size={74}
                />
                <View style={[styles.avatarCameraBadge, { backgroundColor: palette.accentFill }]}>
                  {uploadingAvatar ? (
                    <ActivityIndicator size="small" color="#FFFFFF" />
                  ) : (
                    <AppIcon name="camera" size={13} color="#FFFFFF" />
                  )}
                </View>
              </View>
            </JellyPressable>
          </View>
          <GlassInput
            label={t('auth.nickname')}
            value={displayName}
            onChangeText={setDisplayName}
            placeholder={t('profile.enterName')}
          />
          <JellyPressable
            onPress={() => void handleSaveProfile()}
            disabled={savingProfile}
            haptic="medium"
          >
            <View style={[styles.saveBtn, { backgroundColor: palette.accentFill }]}>
              <Text style={styles.saveBtnText}>{savingProfile ? t('common.saving') : t('common.save')}</Text>
            </View>
          </JellyPressable>
        </View>
      </GlassModal>

      <GlassModal
        visible={interestsOpen}
        onClose={() => setInterestsOpen(false)}
        position="bottom"
      >
        <View style={styles.modalStack}>
          <Text style={[styles.modalTitle, { color: palette.text }]}>{t('profile.chooseInterests')}</Text>
          <View style={styles.interestChipGrid}>
            {interestTopics.map((topic) => {
              const selected = draftInterests.includes(topic.id);
              const tone = resolveInterestColors(palette, topic.tone);
              return (
                <JellyPressable
                  key={topic.id}
                  compact
                  haptic="none"
                  onPress={() => toggleDraftInterest(topic.id)}
                >
                  <View
                    key={`${topic.id}-${selected ? 'on' : 'off'}`}
                    style={[
                      styles.interestChip,
                      {
                        backgroundColor: selected ? palette.accentFill : palette.fillSecondary,
                      },
                    ]}
                  >
                    <AppIcon
                      name={topic.icon}
                      size={15}
                      color={selected ? '#FFFFFF' : tone.solid}
                    />
                    <Text
                      style={[
                        styles.interestChipText,
                        { color: selected ? '#FFFFFF' : palette.text },
                      ]}
                    >
                      {topic.label}
                    </Text>
                  </View>
                </JellyPressable>
              );
            })}
          </View>
          <JellyPressable
            onPress={() => void handleSaveInterests()}
            disabled={savingInterests}
            haptic="none"
          >
            <View style={[styles.saveBtn, { backgroundColor: palette.accentFill }]}>
              <Text style={styles.saveBtnText}>
                {savingInterests ? t('common.saving') : t('common.save')}
              </Text>
            </View>
          </JellyPressable>
        </View>
      </GlassModal>

      <GlassConfirmModal
        visible={clearCacheOpen}
        title={t('profile.clearCacheTitle')}
        message={t('profile.clearCacheMessage', { size: formatByteSize(cacheBytes) })}
        confirmText={t('profile.clearCacheConfirm')}
        loading={clearingCache}
        onConfirm={() => void handleConfirmClearCache()}
        onCancel={() => setClearCacheOpen(false)}
      />

      <GlassConfirmModal
        visible={logoutOpen}
        title={t('profile.logout')}
        message={t('profile.logoutMessage')}
        confirmText={t('profile.logoutConfirm')}
        loading={loggingOut}
        onConfirm={() => void handleConfirmLogout()}
        onCancel={() => setLogoutOpen(false)}
      />
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  heroSection: {
    alignItems: 'center',
    paddingTop: 8,
    paddingBottom: 4,
    gap: 6,
  },
  avatarWrap: {
    position: 'relative',
  },
  avatarCameraBadge: {
    position: 'absolute',
    right: -2,
    bottom: -2,
    width: 28,
    height: 28,
    borderRadius: 14,
    alignItems: 'center',
    justifyContent: 'center',
  },
  modalAvatarCenter: {
    alignItems: 'center',
    paddingVertical: 4,
  },
  heroName: {
    fontSize: 24,
    fontWeight: '700',
    letterSpacing: -0.4,
    marginTop: 6,
  },
  heroSub: {
    fontSize: 13.5,
  },
  editPillWrap: {
    marginTop: 6,
  },
  editPill: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 5,
    height: 32,
    paddingHorizontal: 14,
    borderRadius: Radii.pill,
  },
  editPillText: {
    fontSize: 13,
    fontWeight: '600',
  },
  groupBlock: {
    gap: 7,
  },
  groupCardInner: {
    paddingVertical: 4,
  },
  groupLabel: {
    fontSize: 13,
    fontWeight: '600',
    marginLeft: 14,
  },
  listRow: {
    flexDirection: 'row',
    alignItems: 'center',
    minHeight: 54,
    paddingHorizontal: GROUP_PAD_H,
    gap: 12,
  },
  iconBadge: {
    width: 30,
    height: 30,
    borderRadius: concentric(Radii.card, GROUP_PAD_H),
    alignItems: 'center',
    justifyContent: 'center',
  },
  rowTitle: {
    flex: 1,
    fontSize: 16,
    fontWeight: '500',
  },
  rowValue: {
    flexShrink: 1,
    textAlign: 'right',
    fontSize: 14.5,
    ...Typography.tabular,
  },
  appearanceBlock: {
    paddingHorizontal: GROUP_PAD_H,
    paddingTop: 10,
    paddingBottom: 10,
    gap: 12,
  },
  appearanceHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
  },
  logoutRow: {
    height: 52,
    alignItems: 'center',
    justifyContent: 'center',
  },
  logoutText: {
    fontSize: 16,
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
  languageScroll: {
    maxHeight: 360,
  },
  saveBtn: {
    height: 48,
    borderRadius: MODAL_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  saveBtnText: {
    color: '#FFFFFF',
    fontSize: 15.5,
    fontWeight: '700',
  },
  interestChipGrid: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    justifyContent: 'center',
    paddingVertical: 4,
  },
  interestChip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    height: 36,
    paddingHorizontal: 13,
    borderRadius: MODAL_INNER_RADIUS,
    overflow: 'hidden',
  },
  interestChipText: {
    fontSize: 13.5,
    fontWeight: '600',
  },
});
