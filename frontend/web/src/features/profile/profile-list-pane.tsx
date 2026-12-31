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
  Database,
  Globe,
  Loader2,
  LogOut,
  Plug,
  Shield,
  Sliders,
  Sparkles,
  User,
  Wallet,
} from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { clearSignedMediaCache, yukiApi } from '@/adapters/api.ts';
import { clearLocalMessageCache, getWebCacheSizeBytes } from '@/adapters/chat-db.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { FormField } from '@/components/common/form-field.tsx';
import { SegmentedControl } from '@/components/common/segmented-control.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card.tsx';
import { Input } from '@/components/ui/input.tsx';
import { Switch } from '@/components/ui/switch.tsx';
import { ServerConfigPage } from '@/features/auth/server-page.tsx';
import { McpPage } from '@/features/profile/mcp-page.tsx';
import { SecurityPage } from '@/features/profile/security-page.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { cn } from '@/lib/cn.ts';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation, useLanguageSettings } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

type SettingsSection = 'account' | 'preferences' | 'mcp' | 'security' | 'server';

const LANGUAGE_OPTIONS: readonly LanguagePreference[] = [
  'system',
  ...(Object.keys(APP_LANGUAGES) as AppLanguage[]),
];

export function ProfileListPane() {
  const { t } = useAppTranslation();
  const language = useLanguageSettings();
  const { palette, preference, setPreference } = useAppTheme();
  const navigate = useNavigate();
  const { user, logout, updateProfile } = useAuth();

  const fileInputRef = useRef<HTMLInputElement>(null);
  const [section, setSection] = useState<SettingsSection>('account');

  const [creditAccount, setCreditAccount] = useState<CreditAccount | null>(null);
  const [languageBusy, setLanguageBusy] = useState(false);

  const [displayNameDraft, setDisplayNameDraft] = useState<string | null>(null);
  const displayName = displayNameDraft ?? user?.displayName ?? user?.username ?? '';
  const [avatarLocalUri, setAvatarLocalUri] = useState<string | null>(null);
  const [uploadingAvatar, setUploadingAvatar] = useState(false);
  const [savingProfile, setSavingProfile] = useState(false);

  const [remoteInterests, setRemoteInterests] = useState<InterestTopic[]>([]);
  const interestTopics = getInterestCards(remoteInterests, t);
  const [draftInterestsOverride, setDraftInterestsOverride] = useState<string[] | null>(null);
  const draftInterests = draftInterestsOverride ?? user?.settings?.interests ?? [];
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
      yukiApi.getCreditAccount().catch(() => null),
      getWebCacheSizeBytes().catch(() => 0),
    ]).then(([creditRes, usageBytes]) => {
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
      setDisplayNameDraft(null);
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
      setDraftInterestsOverride(null);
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

  const proactiveEnabled = user?.settings?.proactiveEnabled ?? true;
  const userTitle = user?.displayName || user?.username || t('profile.defaultUser');
  const userHandle = [user?.username ? `@${user.username}` : '', user?.email || '']
    .filter(Boolean)
    .join(' · ');

  const navItems: Array<{ id: SettingsSection; label: string; icon: typeof User }> = [
    { id: 'account', label: t('tabs.profile'), icon: User },
    { id: 'preferences', label: t('profile.preferences'), icon: Sliders },
    { id: 'mcp', label: t('profile.customMcp'), icon: Plug },
    { id: 'security', label: t('security.title'), icon: Shield },
    { id: 'server', label: t('auth.serverAddress'), icon: Globe },
  ];

  return (
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar
        title={t('tabs.profile')}
        actions={
          <Button
            type="button"
            size="sm"
            variant="ghost"
            onClick={() => setLogoutOpen(true)}
            className="text-(--status-danger-fg) hover:bg-(--status-danger-bg) hover:text-(--status-danger-fg)"
          >
            <LogOut className="size-3.5" />
            {t('profile.logout')}
          </Button>
        }
      />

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

      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto grid w-full max-w-5xl grid-cols-1 items-start gap-6 md:grid-cols-[200px_1fr]">
          {/* Section Navigation */}
          <nav
            aria-label={t('tabs.profile')}
            className="flex flex-row gap-1 overflow-x-auto pb-1 md:flex-col md:overflow-visible"
          >
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = section === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setSection(item.id)}
                  className={cn(
                    'flex h-9 shrink-0 items-center gap-2.5 rounded-xl border-0 px-3 text-[13px] font-medium transition-colors',
                    active
                      ? 'bg-(--bg-cell) text-foreground shadow-[0_1px_2px_rgba(0,0,0,0.05)]'
                      : 'bg-transparent text-muted-foreground hover:bg-(--fill-1) hover:text-foreground',
                  )}
                >
                  <Icon
                    className={cn('size-4 shrink-0', active ? 'text-(--accent)' : 'text-(--label-3)')}
                  />
                  <span>{item.label}</span>
                </button>
              );
            })}
          </nav>

          {/* Active Section Pane */}
          <div className="min-w-0">
            {section === 'account' ? (
              <div className="space-y-5">
                {/* Profile Card */}
                <Card>
                  <CardContent className="space-y-5">
                    <div className="flex items-center gap-4">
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
                          size={68}
                        />
                        <span className="absolute inset-0 flex items-center justify-center rounded-full bg-black/40 opacity-0 transition-opacity group-hover:opacity-100">
                          {uploadingAvatar ? (
                            <Loader2 className="size-5 animate-spin text-white" />
                          ) : (
                            <Camera className="size-5 text-white" />
                          )}
                        </span>
                      </button>

                      <div className="min-w-0 space-y-0.5">
                        <h2 className="truncate text-[17px] font-bold text-foreground">
                          {userTitle}
                        </h2>
                        {userHandle ? (
                          <p className="truncate text-[12.5px] text-muted-foreground">
                            {userHandle}
                          </p>
                        ) : null}
                      </div>
                    </div>

                    <form
                      onSubmit={(e) => {
                        e.preventDefault();
                        void handleSaveProfile();
                      }}
                      className="flex flex-wrap items-end gap-3"
                    >
                      <FormField
                        htmlFor="profile-display-name"
                        label={t('auth.nickname')}
                        className="min-w-[220px] flex-1"
                      >
                        <Input
                          id="profile-display-name"
                          value={displayName}
                          onChange={(e) => setDisplayNameDraft(e.target.value)}
                          placeholder={t('profile.enterName')}
                        />
                      </FormField>
                      <Button type="submit" disabled={savingProfile || !displayName.trim()}>
                        {savingProfile ? t('common.saving') : t('common.save')}
                      </Button>
                    </form>
                  </CardContent>
                </Card>

                {/* Credits Overview Shortcut */}
                {creditAccount ? (
                  <Card>
                    <CardContent className="flex items-center justify-between gap-4 py-4">
                      <div className="flex items-center gap-3">
                        <span className="flex size-9 shrink-0 items-center justify-center rounded-xl bg-(--status-success-bg) text-(--status-success-fg)">
                          <Wallet className="size-4.5" />
                        </span>
                        <div>
                          <p className="text-[13.5px] font-medium text-foreground">
                            {t('profile.credits')}
                          </p>
                          <p className="tabular-nums text-[12.5px] text-muted-foreground">
                            {creditAccount.status === 'frozen'
                              ? t('profile.creditsFrozen')
                              : formatUsdMicros(creditAccount.availableUsdMicros)}
                          </p>
                        </div>
                      </div>
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        onClick={() => navigate('/credits')}
                      >
                        {t('credits.title')}
                      </Button>
                    </CardContent>
                  </Card>
                ) : null}

                {/* Interests Card */}
                <Card>
                  <CardHeader className="flex flex-row items-center justify-between gap-3">
                    <div className="flex items-center gap-2">
                      <Sparkles className="size-4 text-(--accent)" />
                      <CardTitle>{t('profile.interests')}</CardTitle>
                    </div>
                    <Button
                      type="button"
                      size="sm"
                      disabled={savingInterests}
                      onClick={() => void handleSaveInterests()}
                    >
                      {savingInterests ? t('common.saving') : t('common.save')}
                    </Button>
                  </CardHeader>
                  <CardContent>
                    <div className="flex flex-wrap gap-2">
                      {interestTopics.map((topic) => {
                        const selected = draftInterests.includes(topic.id);
                        const tone = resolveInterestColors(palette, topic.tone);
                        return (
                          <button
                            key={topic.id}
                            type="button"
                            onClick={() =>
                              setDraftInterestsOverride((prev) => {
                                const current = prev ?? user?.settings?.interests ?? [];
                                return current.includes(topic.id)
                                  ? current.filter((x) => x !== topic.id)
                                  : [...current, topic.id];
                              })
                            }
                            className={cn(
                              'inline-flex h-8.5 items-center gap-1.5 rounded-full border-0 px-3.5 text-[12.5px] font-medium transition-colors',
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
                  </CardContent>
                </Card>
              </div>
            ) : null}

            {section === 'preferences' ? (
              <div className="space-y-5">
                <Card>
                  <CardHeader>
                    <CardTitle>{t('profile.appearance')}</CardTitle>
                  </CardHeader>
                  <CardContent className="space-y-5">
                    <SegmentedControl
                      value={preference}
                      onValueChange={setPreference}
                      options={appearanceOptions}
                      ariaLabel={t('profile.appearance')}
                      className="w-full [&>button]:flex-1"
                    />

                    <div className="flex items-center justify-between gap-4 border-t border-(--border-subtle) pt-4">
                      <span className="text-[13.5px] font-medium text-foreground">
                        {t('profile.proactive')}
                      </span>
                      <Switch
                        checked={proactiveEnabled}
                        disabled={proactiveBusy}
                        onCheckedChange={(val) => void handleToggleProactive(val)}
                        aria-label={t('profile.proactive')}
                      />
                    </div>
                  </CardContent>
                </Card>

                <Card>
                  <CardHeader>
                    <CardTitle>{t('profile.language')}</CardTitle>
                  </CardHeader>
                  <CardContent className="grid grid-cols-1 gap-1.5 sm:grid-cols-2">
                    {LANGUAGE_OPTIONS.map((opt) => {
                      const selected = language.preference === opt;
                      return (
                        <button
                          key={opt}
                          type="button"
                          disabled={languageBusy}
                          onClick={() => void handleSelectLanguage(opt)}
                          className={cn(
                            'flex h-10 items-center justify-between rounded-xl border-0 px-3.5 text-left text-[13px] font-medium transition-colors',
                            selected
                              ? 'bg-(--accent-soft) text-(--accent)'
                              : 'bg-(--fill-1) text-foreground hover:bg-(--fill-2)',
                          )}
                        >
                          <span>{opt === 'system' ? t('common.system') : APP_LANGUAGES[opt]}</span>
                          {selected ? <Check className="size-4 shrink-0" /> : null}
                        </button>
                      );
                    })}
                  </CardContent>
                </Card>

                <Card>
                  <CardContent className="flex items-center justify-between gap-4 py-4">
                    <div className="flex items-center gap-3">
                      <span className="flex size-9 shrink-0 items-center justify-center rounded-xl bg-(--status-warning-bg) text-(--status-warning-fg)">
                        <Database className="size-4" />
                      </span>
                      <div>
                        <p className="text-[13.5px] font-medium text-foreground">
                          {t('profile.storageCache')}
                        </p>
                        <p className="tabular-nums text-[12px] text-muted-foreground">
                          {formatByteSize(cacheBytes)}
                        </p>
                      </div>
                    </div>
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      onClick={() => setClearCacheOpen(true)}
                    >
                      {t('profile.clearCacheConfirm')}
                    </Button>
                  </CardContent>
                </Card>
              </div>
            ) : null}

            {section === 'mcp' ? <McpPage embedded /> : null}
            {section === 'security' ? <SecurityPage embedded /> : null}
            {section === 'server' ? <ServerConfigPage embedded /> : null}
          </div>
        </div>
      </div>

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
