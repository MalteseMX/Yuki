import {
  ApiError,
  APP_LANGUAGES,
  formatByteSize,
  formatUsdMicros,
  getInterestCards,
  resolveInterestColors,
  type AppLanguage,
  type CreditAccount,
  type InterestTopic,
  type LanguagePreference,
  type ThemePreference,
} from '@yuki/core';
import {
  Camera,
  Check,
  ChevronRight,
  Clock,
  Contrast,
  Database,
  Globe,
  Loader2,
  LogOut,
  MessageSquare,
  Pencil,
  Plug,
  Shield,
  Sparkles,
  Wallet,
} from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { toast } from 'sonner';
import { clearSignedMediaCache, yukiApi } from '@/adapters/api.ts';
import { clearLocalMessageCache, getWebCacheSizeBytes } from '@/adapters/chat-db.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { FormField } from '@/components/common/form-field.tsx';
import { SegmentedControl } from '@/components/common/segmented-control.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog.tsx';
import { Input } from '@/components/ui/input.tsx';
import { Switch } from '@/components/ui/switch.tsx';
import { cn } from '@/lib/cn.ts';
import { useAuth } from '@/stores/auth-context.tsx';
import { useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation, useLanguageSettings } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

const LANGUAGE_OPTIONS: readonly LanguagePreference[] = [
  'system',
  ...(Object.keys(APP_LANGUAGES) as AppLanguage[]),
];

function ListLinkRow({
  icon,
  title,
  value,
  active = false,
  onClick,
}: {
  icon: React.ReactNode;
  title: string;
  value?: string;
  active?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className={cn(
        'flex min-h-10.5 w-full items-center gap-2.5 border-0 px-3 text-left transition-colors',
        active
          ? 'bg-(--accent-soft) text-foreground'
          : 'bg-transparent text-foreground hover:bg-(--fill-1)',
      )}
    >
      <span className="flex size-6 shrink-0 items-center justify-center text-muted-foreground">
        {icon}
      </span>
      <span className="min-w-0 flex-1 truncate text-[13px] font-medium">{title}</span>
      {value ? (
        <span className="tabular-nums max-w-[92px] shrink-0 truncate text-right text-[11.5px] text-muted-foreground">
          {value}
        </span>
      ) : null}
      <ChevronRight className="size-3.5 shrink-0 text-(--label-3)" />
    </button>
  );
}

export function ProfileListPane() {
  const { t, locale } = useAppTranslation();
  const language = useLanguageSettings();
  const { palette, preference, setPreference } = useAppTheme();
  const navigate = useNavigate();
  const location = useLocation();
  const { user, logout, updateProfile } = useAuth();
  const { assistants } = useChatAssistants();

  const fileInputRef = useRef<HTMLInputElement>(null);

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

  const appearanceOptions: Array<{ value: ThemePreference; label: string }> = [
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
      toast.success(t('common.save'));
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
      toast.success(t('common.save'));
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
    <div className="flex h-full flex-col overflow-hidden select-none">
      {/* Header */}
      <header className="yuki-window-drag flex h-13 shrink-0 items-center justify-between gap-2 border-b border-(--separator)/60 px-3.5">
        <h1 className="m-0 truncate text-[15px] font-semibold tracking-[-0.015em] text-foreground">
          {t('tabs.profile')}
        </h1>
      </header>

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

      <div className="yuki-scroll flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-3 pt-4 pb-6">
        {/* Compact Profile Hero */}
        <div className="flex flex-col items-center gap-1.5 text-center">
          <button
            type="button"
            disabled={uploadingAvatar}
            onClick={() => fileInputRef.current?.click()}
            aria-label={t('profile.changeAvatar')}
            className="group relative rounded-full border-0 bg-transparent p-0"
          >
            <AvatarBadge
              name={userTitle}
              seed={user?.id || 'me'}
              assetId={user?.avatarAssetId}
              imageUrl={avatarLocalUri}
              size={60}
            />
            <span className="absolute inset-0 flex items-center justify-center rounded-full bg-black/40 opacity-0 transition-opacity group-hover:opacity-100">
              {uploadingAvatar ? (
                <Loader2 className="size-4 animate-spin text-white" />
              ) : (
                <Camera className="size-4 text-white" />
              )}
            </span>
          </button>

          <p className="mt-1 max-w-full truncate text-[15.5px] font-semibold text-foreground">
            {userTitle}
          </p>
          {userHandle ? (
            <p className="max-w-full truncate text-[12px] text-muted-foreground">{userHandle}</p>
          ) : null}

          <Button
            type="button"
            size="xs"
            variant="secondary"
            className="mt-1"
            onClick={() => {
              setDisplayName(user?.displayName ?? user?.username ?? '');
              setEditOpen(true);
            }}
          >
            <Pencil className="size-3" />
            {t('profile.edit')}
          </Button>
        </div>

        {/* Group 1: Features & Extensions (opens in right detail pane) */}
        <div className="space-y-1.5">
          <p className="px-1.5 text-[11px] font-semibold tracking-wider text-muted-foreground uppercase">
            {t('profile.features')}
          </p>
          <div className="divide-y divide-(--border-subtle) overflow-hidden rounded-xl bg-(--bg-cell) shadow-(--shadow-control)">
            {creditAccount ? (
              <ListLinkRow
                icon={<Wallet className="size-4 text-(--status-success-fg)" />}
                title={t('profile.credits')}
                value={
                  creditAccount.status === 'frozen'
                    ? t('profile.creditsFrozen')
                    : formatUsdMicros(creditAccount.availableUsdMicros)
                }
                active={location.pathname.startsWith('/credits')}
                onClick={() => navigate('/credits')}
              />
            ) : null}
            <ListLinkRow
              icon={<Plug className="size-4 text-(--purple)" />}
              title={t('profile.customMcp')}
              value={t('profile.mcpEnabled', { count: mcpEnabledCount })}
              active={location.pathname.startsWith('/mcp')}
              onClick={() => navigate('/mcp')}
            />
            <ListLinkRow
              icon={<Clock className="size-4 text-(--status-warning-fg)" />}
              title={t('schedule.title')}
              value={t('profile.activeSchedules', { count: activeSchedulesCount })}
              onClick={() => navigate('/schedules')}
            />
            <ListLinkRow
              icon={<MessageSquare className="size-4 text-(--accent)" />}
              title={t('profile.assistants')}
              value={t('profile.assistantCount', { count: activeAssistantsCount })}
              onClick={() => navigate('/chats')}
            />
            <ListLinkRow
              icon={<Shield className="size-4 text-(--status-success-fg)" />}
              title={t('security.title')}
              value={user?.totpEnabled ? t('security.totpOn') : undefined}
              active={location.pathname.startsWith('/security')}
              onClick={() => navigate('/security')}
            />
          </div>
        </div>

        {/* Group 2: Preferences */}
        <div className="space-y-1.5">
          <p className="px-1.5 text-[11px] font-semibold tracking-wider text-muted-foreground uppercase">
            {t('profile.preferences')}
          </p>
          <div className="divide-y divide-(--border-subtle) overflow-hidden rounded-xl bg-(--bg-cell) shadow-(--shadow-control)">
            <ListLinkRow
              icon={<Sparkles className="size-4 text-(--accent)" />}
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

            <div className="flex min-h-10.5 items-center gap-2.5 px-3">
              <span className="flex size-6 shrink-0 items-center justify-center text-(--purple)">
                <MessageSquare className="size-4" />
              </span>
              <span className="min-w-0 flex-1 truncate text-[13px] font-medium text-foreground">
                {t('profile.proactive')}
              </span>
              <Switch
                checked={proactiveEnabled}
                disabled={proactiveBusy}
                onCheckedChange={(val) => void handleToggleProactive(val)}
                aria-label={t('profile.proactive')}
              />
            </div>

            <div className="space-y-2 px-3 py-2.5">
              <div className="flex items-center gap-2.5">
                <span className="flex size-6 shrink-0 items-center justify-center text-(--accent)">
                  <Contrast className="size-4" />
                </span>
                <span className="text-[13px] font-medium text-foreground">
                  {t('profile.appearance')}
                </span>
              </div>
              <SegmentedControl
                value={preference}
                onValueChange={setPreference}
                options={appearanceOptions}
                ariaLabel={t('profile.appearance')}
                className="w-full [&>button]:flex-1"
              />
            </div>

            <ListLinkRow
              icon={<Globe className="size-4 text-(--accent)" />}
              title={t('profile.language')}
              value={language.preference === 'system' ? t('common.system') : APP_LANGUAGES[locale]}
              onClick={() => setLanguageOpen(true)}
            />

            <ListLinkRow
              icon={<Database className="size-4 text-(--status-warning-fg)" />}
              title={t('profile.storageCache')}
              value={formatByteSize(cacheBytes)}
              onClick={() => setClearCacheOpen(true)}
            />
          </div>
        </div>

        {/* Sign Out */}
        <Button
          type="button"
          variant="ghost"
          onClick={() => setLogoutOpen(true)}
          className="w-full justify-center rounded-xl bg-(--bg-cell) text-(--status-danger-fg) shadow-(--shadow-control) hover:bg-(--status-danger-bg) hover:text-(--status-danger-fg)"
        >
          <LogOut className="size-3.5" />
          {t('profile.logout')}
        </Button>
      </div>

      {/* Language Dialog */}
      <Dialog open={languageOpen} onOpenChange={(open) => !languageBusy && setLanguageOpen(open)}>
        <DialogContent className="max-w-sm">
          <DialogHeader>
            <DialogTitle>{t('profile.language')}</DialogTitle>
          </DialogHeader>
          <div className="max-h-[340px] space-y-1 overflow-y-auto">
            {LANGUAGE_OPTIONS.map((opt) => {
              const selected = language.preference === opt;
              return (
                <button
                  key={opt}
                  type="button"
                  disabled={languageBusy}
                  onClick={() => void handleSelectLanguage(opt)}
                  className={cn(
                    'flex h-10 w-full items-center justify-between rounded-xl border-0 px-3 text-left text-[13.5px] font-medium transition-colors',
                    selected
                      ? 'bg-(--accent-soft) text-(--accent)'
                      : 'bg-transparent text-foreground hover:bg-(--fill-2)',
                  )}
                >
                  <span>{opt === 'system' ? t('common.system') : APP_LANGUAGES[opt]}</span>
                  {selected ? <Check className="size-4 shrink-0" /> : null}
                </button>
              );
            })}
          </div>
        </DialogContent>
      </Dialog>

      {/* Edit Profile Dialog */}
      <Dialog open={editOpen} onOpenChange={setEditOpen}>
        <DialogContent className="max-w-sm">
          <DialogHeader>
            <DialogTitle>{t('profile.edit')}</DialogTitle>
          </DialogHeader>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void handleSaveProfile();
            }}
            className="space-y-4"
          >
            <div className="flex justify-center">
              <button
                type="button"
                disabled={uploadingAvatar}
                onClick={() => fileInputRef.current?.click()}
                aria-label={t('profile.changeAvatar')}
                className="group relative rounded-full border-0 bg-transparent p-0"
              >
                <AvatarBadge
                  name={displayName.trim() || userTitle}
                  seed={user?.id || 'me'}
                  assetId={user?.avatarAssetId}
                  imageUrl={avatarLocalUri}
                  size={68}
                />
                <span className="absolute inset-0 flex items-center justify-center rounded-full bg-black/40 opacity-0 transition-opacity group-hover:opacity-100">
                  <Camera className="size-4 text-white" />
                </span>
              </button>
            </div>
            <FormField htmlFor="edit-profile-name" label={t('auth.nickname')} required>
              <Input
                id="edit-profile-name"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder={t('profile.enterName')}
              />
            </FormField>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setEditOpen(false)}>
                {t('common.cancel')}
              </Button>
              <Button type="submit" disabled={savingProfile || !displayName.trim()}>
                {savingProfile ? t('common.saving') : t('common.save')}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      {/* Interests Dialog */}
      <Dialog open={interestsOpen} onOpenChange={setInterestsOpen}>
        <DialogContent className="max-w-md">
          <DialogHeader>
            <DialogTitle>{t('profile.chooseInterests')}</DialogTitle>
          </DialogHeader>
          <div className="flex flex-wrap gap-2 py-1">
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
                  className={cn(
                    'inline-flex h-8.5 items-center gap-1.5 rounded-full border-0 px-3 text-[12.5px] font-medium transition-colors',
                    selected
                      ? 'bg-(--accent) text-white'
                      : 'bg-(--fill-2) text-foreground hover:bg-(--fill-3)',
                  )}
                >
                  <AppIcon
                    name={topic.icon}
                    size={14}
                    color={selected ? '#FFFFFF' : tone.solid}
                  />
                  <span>{topic.label}</span>
                </button>
              );
            })}
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setInterestsOpen(false)}>
              {t('common.cancel')}
            </Button>
            <Button
              type="button"
              disabled={savingInterests}
              onClick={() => void handleSaveInterests()}
            >
              {savingInterests ? t('common.saving') : t('common.save')}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <ConfirmDialog
        open={clearCacheOpen}
        onOpenChange={setClearCacheOpen}
        title={t('profile.clearCacheTitle')}
        description={t('profile.clearCacheMessage', { size: formatByteSize(cacheBytes) })}
        confirmLabel={t('profile.clearCacheConfirm')}
        cancelLabel={t('common.cancel')}
        loading={clearingCache}
        onConfirm={handleConfirmClearCache}
      />

      <ConfirmDialog
        open={logoutOpen}
        onOpenChange={setLogoutOpen}
        title={t('profile.logout')}
        description={t('profile.logoutMessage')}
        confirmLabel={t('profile.logoutConfirm')}
        cancelLabel={t('common.cancel')}
        loading={loggingOut}
        onConfirm={handleConfirmLogout}
      />
    </div>
  );
}
