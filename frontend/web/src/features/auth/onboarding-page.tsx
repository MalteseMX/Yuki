import { getInterestCards, resolveInterestColors, type InterestTopic } from '@yuki/core';
import { Check, Loader2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { yukiApi } from '@/adapters/api.ts';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { Button } from '@/components/ui/button.tsx';
import { cn } from '@/lib/cn.ts';
import { useAuth } from '@/stores/auth-context.tsx';
import { useChatActions } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

export function OnboardingPage() {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const navigate = useNavigate();
  const { user, updateProfile } = useAuth();
  const { upsertAssistantLocal } = useChatActions();

  const [remoteTopics, setRemoteTopics] = useState<InterestTopic[]>([]);
  const topics = getInterestCards(remoteTopics, t);
  const [selected, setSelected] = useState<string[]>(() => user?.settings?.interests ?? []);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    let active = true;
    yukiApi
      .listInterests()
      .then((res) => {
        if (active && res.items?.length) setRemoteTopics(res.items);
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, []);

  const toggleTopic = (id: string) => {
    setSelected((prev) =>
      prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id],
    );
  };

  const ensureStarterAssistant = async (): Promise<string | null> => {
    try {
      const existing = await yukiApi.listAssistants(false);
      const active = (existing.items ?? []).filter((a) => !a.archived);
      if (active.length > 0) {
        upsertAssistantLocal(active[0]);
        return active[0].id;
      }
      const tplRes = await yukiApi.listTemplates().catch(() => ({ items: [] }));
      const sorted = [...(tplRes.items ?? [])].sort((a, b) => a.sortOrder - b.sortOrder);
      const created =
        sorted.length > 0
          ? await yukiApi.createAssistant({ templateId: sorted[0].id })
          : await yukiApi.createAssistant({
              name: t('assistant.preset.productivityName'),
              bio: t('assistant.preset.productivityDescription'),
              systemPrompt: t('assistant.preset.productivityPrompt'),
              toolConfig: { tavilyEnabled: true, mcpIds: [], reviewPolicy: 'default' },
            });
      upsertAssistantLocal(created);
      return created.id;
    } catch {
      return null;
    }
  };

  const handleFinish = async (skip: boolean) => {
    if (saving) return;
    setSaving(true);
    let starterId: string | null = null;
    try {
      await updateProfile({
        settings: {
          ...(user?.settings ?? {}),
          interests: skip ? [] : selected,
          onboardingCompleted: true,
        },
      });
      starterId = await ensureStarterAssistant();
    } catch {
      // Non-blocking on transient network issues
    } finally {
      setSaving(false);
      navigate(starterId ? `/chat/${starterId}` : '/chats', { replace: true });
    }
  };

  const count = selected.length;

  return (
    <main className="relative flex min-h-dvh items-center justify-center bg-(--bg-grouped) px-4 py-12">
      <div className="yuki-window-drag fixed inset-x-0 top-0 h-12" aria-hidden="true" />
      <div className="apple-surface w-full max-w-[640px] rounded-[24px] p-8">
        <div className="mb-6">
          <h1 className="text-[22px] font-semibold tracking-[-0.015em] text-foreground">
            {t('onboarding.title')}
          </h1>
          <p className="mt-1.5 text-[13.5px] leading-relaxed text-muted-foreground">
            {t('onboarding.description')}
          </p>
        </div>

        <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2 md:grid-cols-3">
          {topics.map((topic) => {
            const isSelected = selected.includes(topic.id);
            const tone = resolveInterestColors(palette, topic.tone);
            return (
              <button
                key={topic.id}
                type="button"
                aria-pressed={isSelected}
                onClick={() => toggleTopic(topic.id)}
                className={cn(
                  'flex flex-col gap-2 rounded-[14px] p-3.5 text-left transition-all',
                  isSelected
                    ? 'bg-primary text-primary-foreground shadow-xs'
                    : 'bg-(--bg-2) text-foreground hover:bg-(--fill)',
                )}
              >
                <div className="flex items-center justify-between">
                  <span
                    className="flex size-8 items-center justify-center rounded-[9px]"
                    style={{
                      backgroundColor: isSelected ? 'rgba(255, 255, 255, 0.2)' : tone.soft,
                    }}
                  >
                    <AppIcon
                      name={topic.icon}
                      size={16}
                      color={isSelected ? '#FFFFFF' : tone.solid}
                    />
                  </span>
                  {isSelected ? (
                    <span className="flex size-5 items-center justify-center rounded-full bg-white text-primary">
                      <Check className="size-3" strokeWidth={2.5} aria-hidden="true" />
                    </span>
                  ) : null}
                </div>
                <div className="min-w-0">
                  <p className="truncate text-[13.5px] font-semibold">{topic.label}</p>
                  <p
                    className={cn(
                      'mt-0.5 line-clamp-2 text-[11.5px] leading-snug',
                      isSelected ? 'text-white/85' : 'text-muted-foreground',
                    )}
                  >
                    {topic.subtitle}
                  </p>
                </div>
              </button>
            );
          })}
        </div>

        <div className="mt-7 flex items-center justify-end gap-2.5">
          {count === 0 ? (
            <Button
              type="button"
              variant="ghost"
              disabled={saving}
              onClick={() => void handleFinish(true)}
            >
              {t('onboarding.skip')}
            </Button>
          ) : null}
          <Button type="button" disabled={saving} onClick={() => void handleFinish(false)}>
            {saving ? <Loader2 className="size-4 animate-spin" aria-hidden="true" /> : null}
            {saving
              ? t('common.saving')
              : count > 0
                ? t('onboarding.startSelected', { count })
                : t('onboarding.start')}
          </Button>
        </div>
      </div>
    </main>
  );
}
