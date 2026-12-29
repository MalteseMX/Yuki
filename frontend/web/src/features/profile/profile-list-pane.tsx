import {
  ApiError,
  APP_LANGUAGES,
  concentric,
  formatByteSize,
  formatUsdMicros,
  getInterestCards,
  Radii,
  resolveInterestColors,
  type AppIconName,
  type AppLanguage,
  type CreditAccount,
  type InterestTopic,
  type LanguagePreference,
  type ThemePreference,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import {
  clearSignedMediaCache,
  getDisplayApiBaseUrl,
  subscribeApiBaseUrl,
  yukiApi,
} from '@/adapters/api.ts';
import { clearLocalMessageCache, getWebCacheSizeBytes } from '@/adapters/chat-db.ts';
import {
  GlassConfirmModal,
  GlassModal,
} from '@/components/glass/glass-modal.tsx';
import { MODAL_INNER_RADIUS } from '@/components/glass/modal-constants.ts';
import { BentoCard } from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { AppleSwitch, GlassInput, SegmentedPills } from '@/components/ui/glass-input.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { useChat } from '@/stores/chat-context.tsx';
import { useAppTranslation, useLanguageSettings } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

const GROUP_PAD_H = 14;
const ICON_BADGE_RADIUS = concentric(Radii.card, GROUP_PAD_H);
const SEGMENT_OUTER_RADIUS = concentric(Radii.card, GROUP_PAD_H);

const LANGUAGE_OPTIONS: readonly LanguagePreference[] = [
  'system',
  ...(Object.keys(APP_LANGUAGES) as AppLanguage[]),
];

function SettingsLinkRow({
  icon,
  badgeColor,
  title,
  value,
  onClick,
}: {
  icon: AppIconName;
  badgeColor: string;
  title: string;
  value?: string;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className="yuki-pressable flex min-h-[54px] w-full items-center gap-3 border-0 bg-transparent text-left hover:bg-[var(--fill-secondary)]"
      style={{ paddingInline: GROUP_PAD_H }}
    >
      <div
        className="flex size-[30px] shrink-0 items-center justify-center"
        style={{ backgroundColor: badgeColor, borderRadius: ICON_BADGE_RADIUS }}
      >
        <AppIcon name={icon} size={17} color="#FFFFFF" />
      </div>
      <span className="min-w-0 flex-1 text-[16px] font-medium text-[var(--text-primary)]">
        {title}
      </span>
      {value ? (
        <span className="tabular-nums max-w-[140px] shrink truncate text-right text-[14.5px] text-[var(--text-secondary)]">
          {value}
        </span>
      ) : null}
      <AppIcon name="chevron-right" size={17} color="var(--text-tertiary)" />
    </button>
  );
}

/**
 * 1:1 Web mirror of frontend/app/src/app/(tabs)/profile.tsx
 */
export function ProfileListPane() {
  const { t, locale } = useAppTranslation();
  const language = useLanguageSettings();
  const { palette, preference, setPreference } = useAppTheme();
  const navigate = useNavigate();
  const { user, logout, updateProfile } = useAuth();
  const { assistants } = useChat();

  const fileInputRef = useRef<HTMLInputElement>(null);
  const serverUrl = useSyncExternalStore(
    subscribeApiBaseUrl,
    getDisplayApiBaseUrl,
    getDisplayApiBaseUrl,
  );

  const [mcpEnabledCount, setMcpEnabledCount] = useState(0);
  const [activeSchedulesCount, setActiveSchedulesCount] = useState(0);
  const [creditAccount, setCreditAccount] = useState<CreditAccount | null>(null);
  const [languageOpen, setLanguageOpen] = useState(false);
  const [languageBusy, setLanguageBusy] = useState(false);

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

  const appearanceOptions: readonly { value: ThemePreference; label: string }[] = [
    { value: 'system', label: t('common.system') },
    { value: 'light', label: t('profile.light') },
    { value: 'dark', label: t('profile.dark') },
  ];

  const loadStats = useCallback(() => {
    Promise.all([
      yukiApi.listMcpServers().catch(() => ({ items: [] })),
      yukiApi.listAllSchedules().catch(() => ({ items: [] })),
      yukiApi.getCreditAccount().catch(() => null),
      getWebCacheSizeBytes().catch(() => 0),
    ]).then(([mcpRes, schedRes, creditRes, usageBytes]) => {
      setMcpEnabledCount((mcpRes.items ?? []).filter((s) => s.enabled).length);
      setActiveSchedulesCount((schedRes.items ?? []).filter((s) => s.enabled).length);
      if (creditRes) setCreditAccount(creditRes);
      setCacheBytes(usageBytes);
    });
  }, []);

  useEffect(() => {
    loadStats();
    yukiApi
      .listInterests()
      .then((res) => {
        if (res.items?.length) setRemoteInterests(res.items);
      })
      .catch(() => undefined);
  }, [loadStats]);

  const handleSelectLanguage = async (next: LanguagePreference) => {
    if (languageBusy) return;
    setLanguageBusy(true);
    try {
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
      toast.error(t('profile.languageError'));
    } finally {
      setLanguageBusy(false);
    }
  };

  const handleAvatarSelected = async (file: File) => {
    if (uploadingAvatar) return;
    setUploadingAvatar(true);
    const previewUrl = URL.createObjectURL(file);
    try {
      const uploaded = await yukiApi.uploadMedia({
        blob: file,
        name: file.name || `user-avatar-${Date.now()}.jpg`,
        mimeType: file.type || 'image/jpeg',
      });
      await updateProfile({ avatarAssetId: uploaded.id });
      setAvatarLocalUri(previewUrl);
      toast.success(t('profile.avatarUpdated'));
    } catch (err) {
      URL.revokeObjectURL(previewUrl);
      toast.error(err instanceof ApiError ? err.message : t('chat.attachmentFailed'));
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
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setSavingProfile(false);
    }
  };

  const handleSaveInterests = async () => {
    if (savingInterests) return;
    setSavingInterests(true);
    try {
      await updateProfile({
        settings: {
          ...(user?.settings ?? {}),
          interests: draftInterests,
          onboardingCompleted: true,
        },
      });
      setInterestsOpen(false);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setSavingInterests(false);
    }
  };

  const handleToggleProactive = async (next: boolean) => {
    if (proactiveBusy) return;
    setProactiveBusy(true);
    try {
      await updateProfile({
        settings: {
          ...(user?.settings ?? {}),
          proactiveEnabled: next,
        },
      });
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setProactiveBusy(false);
    }
  };

  const handleConfirmClearCache = async () => {
    setClearingCache(true);
    try {
      clearSignedMediaCache();
      await clearLocalMessageCache(user?.id);
      const nextBytes = await getWebCacheSizeBytes();
      setCacheBytes(nextBytes);
      setClearCacheOpen(false);
      toast.success(t('profile.cacheCleared'));
    } catch {
      toast.error(t('common.actionFailed'));
    } finally {
      setClearingCache(false);
    }
  };

  const handleConfirmLogout = async () => {
    setLoggingOut(true);
    try {
      await logout();
      setLogoutOpen(false);
      navigate('/login', { replace: true });
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setLoggingOut(false);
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
    <div className="flex h-full flex-col overflow-hidden">
      {/* Unified 56px Header Bar */}
      <header
        className="yuki-sidebar-topbar flex shrink-0 items-center justify-between gap-2 px-3.5"
        style={{
          paddingTop: 'env(safe-area-inset-top, 0px)',
          minHeight: 'calc(56px + env(safe-area-inset-top, 0px))',
        }}
      >
        <div className="flex h-[56px] min-w-0 items-center">
          <h1 className="m-0 truncate text-[17px] font-bold tracking-[-0.2px] text-[var(--text-primary)]">
            {t('tabs.profile')}
          </h1>
        </div>
      </header>

      <div className="yuki-scroll flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-3.5 pt-5 pb-7">
      <input
        ref={fileInputRef}
        type="file"
        accept="image/*"
        className="hidden"
        onChange={(e) => {
          const f = e.target.files?.[0];
          if (f) void handleAvatarSelected(f);
          e.target.value = '';
        }}
      />

      {/* Borderless Centered Profile Hero */}
      <div className="flex flex-col items-center gap-1.5 pt-2 pb-1 text-center">
        <button
          type="button"
          disabled={uploadingAvatar}
          onClick={() => fileInputRef.current?.click()}
          aria-label={t('profile.changeAvatar')}
          className="yuki-pressable relative border-0 bg-transparent p-0"
        >
          <AvatarBadge
            name={userTitle}
            seed={user?.id || 'me'}
            assetId={user?.avatarAssetId}
            imageUrl={avatarLocalUri}
            size={84}
          />
          <span
            className="absolute -right-0.5 -bottom-0.5 flex size-[28px] items-center justify-center rounded-full text-white"
            style={{ backgroundColor: 'var(--accent-fill)' }}
          >
            {uploadingAvatar ? (
              <Loader2 className="size-3.5 animate-spin text-white" />
            ) : (
              <AppIcon name="camera" size={14} color="#FFFFFF" />
            )}
          </span>
        </button>

        <h1 className="mt-1.5 max-w-full truncate text-[24px] font-bold tracking-[-0.4px] text-[var(--text-primary)]">
          {userTitle}
        </h1>
        {userHandle ? (
          <p className="max-w-full truncate text-[13.5px] text-[var(--text-secondary)]">
            {userHandle}
          </p>
        ) : null}

        <button
          type="button"
          onClick={() => {
            setDisplayName(user?.displayName ?? user?.username ?? '');
            setEditOpen(true);
          }}
          className="yuki-pressable mt-1.5 flex h-[32px] items-center gap-1.5 rounded-full border-0 bg-[var(--card-surface)] px-3.5 text-[13px] font-semibold text-[var(--accent)]"
        >
          <AppIcon name="edit" size={14} color="var(--accent)" />
          <span>{t('profile.edit')}</span>
        </button>
      </div>

      {/* Group 1: Features & Extensions */}
      <div className="flex flex-col gap-[7px]">
        <p className="ml-3.5 text-[13px] font-semibold text-[var(--text-secondary)]">
          {t('profile.features')}
        </p>
        <BentoCard padding={0} radius={Radii.card} contentClassName="py-1">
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
              onClick={() => navigate('/credits')}
            />
          ) : null}
          <SettingsLinkRow
            icon="extension"
            badgeColor={palette.purpleFill}
            title={t('profile.customMcp')}
            value={t('profile.mcpEnabled', { count: mcpEnabledCount })}
            onClick={() => navigate('/mcp')}
          />
          <SettingsLinkRow
            icon="clock"
            badgeColor={palette.warningFill}
            title={t('schedule.title')}
            value={t('profile.activeSchedules', { count: activeSchedulesCount })}
            onClick={() => navigate('/schedules')}
          />
          <SettingsLinkRow
            icon="chat-filled"
            badgeColor={palette.accentFill}
            title={t('profile.assistants')}
            value={t('profile.assistantCount', { count: activeAssistantsCount })}
            onClick={() => navigate('/chats')}
          />
          <SettingsLinkRow
            icon="lock"
            badgeColor={palette.successFill}
            title={t('security.title')}
            value={user?.totpEnabled ? t('security.totpOn') : undefined}
            onClick={() => navigate('/security')}
          />
        </BentoCard>
      </div>

      {/* Group 2: Preferences */}
      <div className="flex flex-col gap-[7px]">
        <p className="ml-3.5 text-[13px] font-semibold text-[var(--text-secondary)]">
          {t('profile.preferences')}
        </p>
        <BentoCard padding={0} radius={Radii.card} contentClassName="py-1">
          <SettingsLinkRow
            icon="sparkles"
            badgeColor={palette.accentFill}
            title={t('profile.interests')}
            value={
              selectedInterestsCount > 0
                ? t('profile.selected', { count: selectedInterestsCount })
                : t('profile.pickInterests')
            }
            onClick={() => {
              setDraftInterests(user?.settings?.interests ?? []);
              setInterestsOpen(true);
            }}
          />

          <div
            className="flex min-h-[54px] items-center gap-3"
            style={{ paddingInline: GROUP_PAD_H }}
          >
            <div
              className="flex size-[30px] shrink-0 items-center justify-center"
              style={{ backgroundColor: palette.purpleFill, borderRadius: ICON_BADGE_RADIUS }}
            >
              <AppIcon name="chat" size={17} color="#FFFFFF" />
            </div>
            <span className="flex-1 text-[16px] font-medium text-[var(--text-primary)]">
              {t('profile.proactive')}
            </span>
            <AppleSwitch
              checked={proactiveEnabled}
              disabled={proactiveBusy}
              onChange={(val) => void handleToggleProactive(val)}
              ariaLabel={t('profile.proactive')}
            />
          </div>

          <div
            className="flex flex-col gap-3 py-2.5"
            style={{ paddingInline: GROUP_PAD_H }}
          >
            <div className="flex items-center gap-3">
              <div
                className="flex size-[30px] shrink-0 items-center justify-center"
                style={{ backgroundColor: palette.accentFill, borderRadius: ICON_BADGE_RADIUS }}
              >
                <AppIcon name="contrast" size={17} color="#FFFFFF" />
              </div>
              <span className="text-[16px] font-medium text-[var(--text-primary)]">
                {t('profile.appearance')}
              </span>
            </div>
            <SegmentedPills
              options={appearanceOptions}
              value={preference}
              onChange={setPreference}
              outerRadius={SEGMENT_OUTER_RADIUS}
              ariaLabel={t('profile.appearance')}
            />
          </div>

          <SettingsLinkRow
            icon="globe"
            badgeColor={palette.accentFill}
            title={t('profile.language')}
            value={language.preference === 'system' ? t('common.system') : APP_LANGUAGES[locale]}
            onClick={() => setLanguageOpen(true)}
          />

          <SettingsLinkRow
            icon="globe"
            badgeColor={palette.successFill}
            title={t('auth.serverAddress')}
            value={serverUrl.replace(/^https?:\/\//i, '')}
            onClick={() => navigate('/server')}
          />

          <SettingsLinkRow
            icon="document"
            badgeColor={palette.warningFill}
            title={t('profile.storageCache')}
            value={formatByteSize(cacheBytes)}
            onClick={() => setClearCacheOpen(true)}
          />
        </BentoCard>
      </div>

      {/* Group 3: Logout */}
      <BentoCard padding={0} radius={Radii.card} onClick={() => setLogoutOpen(true)}>
        <div className="flex h-[52px] items-center justify-center">
          <span className="text-[16px] font-semibold text-[var(--danger)]">
            {t('profile.logout')}
          </span>
        </div>
      </BentoCard>

      {/* Language Picker Modal */}
      <GlassModal
        visible={languageOpen}
        onClose={() => !languageBusy && setLanguageOpen(false)}
        position="bottom"
        ariaLabel={t('profile.language')}
      >
        <h2 className="mb-2 text-center text-[18px] font-bold text-[var(--text-primary)]">
          {t('profile.language')}
        </h2>
        <div className="max-h-[360px] overflow-y-auto">
          {LANGUAGE_OPTIONS.map((opt) => {
            const selected = language.preference === opt;
            return (
              <button
                key={opt}
                type="button"
                disabled={languageBusy}
                onClick={() => void handleSelectLanguage(opt)}
                className="yuki-pressable flex h-[50px] w-full items-center justify-between border-0 bg-transparent px-2 text-left"
              >
                <span className="text-[16px] font-medium text-[var(--text-primary)]">
                  {opt === 'system' ? t('common.system') : APP_LANGUAGES[opt]}
                </span>
                {selected ? <AppIcon name="check" size={20} color="var(--accent)" /> : null}
              </button>
            );
          })}
        </div>
      </GlassModal>

      {/* Edit Profile Modal */}
      <GlassModal
        visible={editOpen}
        onClose={() => setEditOpen(false)}
        position="bottom"
        ariaLabel={t('profile.edit')}
      >
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void handleSaveProfile();
          }}
          className="flex flex-col gap-3.5"
        >
          <h2 className="text-center text-[18px] font-bold text-[var(--text-primary)]">
            {t('profile.edit')}
          </h2>
          <div className="flex justify-center py-1">
            <button
              type="button"
              disabled={uploadingAvatar}
              onClick={() => fileInputRef.current?.click()}
              aria-label={t('profile.changeAvatar')}
              className="yuki-pressable relative border-0 bg-transparent p-0"
            >
              <AvatarBadge
                name={displayName.trim() || userTitle}
                seed={user?.id || 'me'}
                assetId={user?.avatarAssetId}
                imageUrl={avatarLocalUri}
                size={74}
              />
              <span
                className="absolute -right-0.5 -bottom-0.5 flex size-[26px] items-center justify-center rounded-full text-white"
                style={{ backgroundColor: 'var(--accent-fill)' }}
              >
                <AppIcon name="camera" size={13} color="#FFFFFF" />
              </span>
            </button>
          </div>
          <GlassInput
            label={t('auth.nickname')}
            value={displayName}
            onChangeText={setDisplayName}
            placeholder={t('profile.enterName')}
          />
          <button
            type="submit"
            disabled={savingProfile}
            className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[15.5px] font-bold text-white disabled:opacity-50"
            style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
          >
            {savingProfile ? t('common.saving') : t('common.save')}
          </button>
        </form>
      </GlassModal>

      {/* Interests Modal */}
      <GlassModal
        visible={interestsOpen}
        onClose={() => setInterestsOpen(false)}
        position="bottom"
        ariaLabel={t('profile.chooseInterests')}
      >
        <div className="flex flex-col gap-3.5">
          <h2 className="text-center text-[18px] font-bold text-[var(--text-primary)]">
            {t('profile.chooseInterests')}
          </h2>
          <div className="flex flex-wrap justify-center gap-2 py-1">
            {interestTopics.map((topic) => {
              const selected = draftInterests.includes(topic.id);
              const tone = resolveInterestColors(palette, topic.tone);
              return (
                <button
                  key={topic.id}
                  type="button"
                  onClick={() =>
                    setDraftInterests((prev) =>
                      prev.includes(topic.id)
                        ? prev.filter((x) => x !== topic.id)
                        : [...prev, topic.id],
                    )
                  }
                  className="yuki-pressable flex h-[36px] items-center gap-1.5 border-0 px-3.5 text-[13.5px] font-semibold"
                  style={{
                    borderRadius: MODAL_INNER_RADIUS,
                    backgroundColor: selected ? palette.accentFill : palette.fillSecondary,
                    color: selected ? '#FFFFFF' : palette.text,
                  }}
                >
                  <AppIcon
                    name={topic.icon}
                    size={15}
                    color={selected ? '#FFFFFF' : tone.solid}
                  />
                  <span>{topic.label}</span>
                </button>
              );
            })}
          </div>
          <button
            type="button"
            disabled={savingInterests}
            onClick={() => void handleSaveInterests()}
            className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[15.5px] font-bold text-white disabled:opacity-50"
            style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
          >
            {savingInterests ? t('common.saving') : t('common.save')}
          </button>
        </div>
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
      </div>
    </div>
  );
}
