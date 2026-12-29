import {
  concentric,
  getInterestCards,
  Radii,
  resolveInterestColors,
  type InterestTopic,
} from '@yuki/core';
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { yukiApi } from '@/adapters/api.ts';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';
import { useAppTheme } from '@/stores/theme-context.tsx';

const CARD_RADIUS = Radii.card;
const CARD_PAD = 14;
const ICON_RADIUS = concentric(CARD_RADIUS, CARD_PAD);

/**
 * 1:1 Web mirror of App's /(auth)/onboarding.tsx — 2-column Bento interest cards
 * with solid accent active state, concentric icon badges, and bottom CTA bar.
 */
export function OnboardingPage() {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const navigate = useNavigate();
  const { user, updateProfile } = useAuth();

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

  const handleFinish = async (skip: boolean) => {
    if (saving) return;
    setSaving(true);
    try {
      await updateProfile({
        settings: {
          ...(user?.settings ?? {}),
          interests: skip ? [] : selected,
          onboardingCompleted: true,
        },
      });
    } catch {
      // Non-blocking on transient network issues
    } finally {
      setSaving(false);
      navigate('/chats', { replace: true });
    }
  };

  const count = selected.length;

  return (
    <div className="yuki-standalone-page relative flex min-h-dvh flex-col bg-[var(--canvas-base)]">
      <div className="yuki-window-drag absolute inset-x-0 top-0 h-[48px]" aria-hidden="true" />
      <main className="yuki-scroll yuki-scroll-with-dock mx-auto w-full max-w-[520px] flex-1 overflow-y-auto px-4 pt-[max(52px,env(safe-area-inset-top,52px))] pb-[140px]">
        <div className="mb-[22px] flex flex-col gap-2 px-1">
          <h1 className="text-[20px] font-bold tracking-[-0.5px] text-[var(--text-primary)]">
            {t('onboarding.title')}
          </h1>
          <p className="text-[13px] leading-[19px] text-[var(--text-secondary)]">
            {t('onboarding.description')}
          </p>
        </div>

        <div className="grid grid-cols-2 gap-3">
          {topics.map((topic) => {
            const isSelected = selected.includes(topic.id);
            const tone = resolveInterestColors(palette, topic.tone);
            return (
              <button
                key={topic.id}
                type="button"
                aria-pressed={isSelected}
                onClick={() => toggleTopic(topic.id)}
                className="yuki-pressable flex min-h-[122px] w-full flex-col gap-1.5 overflow-hidden border-0 text-left transition-colors"
                style={{
                  borderRadius: CARD_RADIUS,
                  padding: CARD_PAD,
                  backgroundColor: isSelected ? palette.accentFill : palette.cardSurface,
                }}
              >
                <div className="mb-1 flex items-center justify-between">
                  <div
                    className="flex size-[34px] items-center justify-center"
                    style={{
                      borderRadius: ICON_RADIUS,
                      backgroundColor: isSelected ? 'rgba(255, 255, 255, 0.22)' : tone.soft,
                    }}
                  >
                    <AppIcon
                      name={topic.icon}
                      size={18}
                      color={isSelected ? '#FFFFFF' : tone.solid}
                    />
                  </div>

                  <div
                    className="flex size-[22px] items-center justify-center rounded-full"
                    style={{
                      backgroundColor: isSelected ? '#FFFFFF' : palette.fillSecondary,
                    }}
                  >
                    {isSelected ? <AppIcon name="check" size={13} color={palette.accent} /> : null}
                  </div>
                </div>

                <span
                  className="truncate text-[13.5px] font-bold"
                  style={{ color: isSelected ? '#FFFFFF' : palette.text }}
                >
                  {topic.label}
                </span>
                <span
                  className="line-clamp-2 text-[11.5px] leading-[16.5px]"
                  style={{
                    color: isSelected ? 'rgba(255, 255, 255, 0.84)' : palette.textSecondary,
                  }}
                >
                  {topic.subtitle}
                </span>
              </button>
            );
          })}
        </div>
      </main>

      <div className="yuki-scroll-edge-bottom fixed inset-x-0 bottom-0 px-4 pt-6 pb-[max(24px,env(safe-area-inset-bottom,24px))]">
        <div className="mx-auto flex w-full max-w-[560px] flex-col gap-1.5">
          <button
            type="button"
            disabled={saving}
            onClick={() => void handleFinish(false)}
            className="yuki-pressable flex h-[52px] w-full items-center justify-center border-0 text-[14px] font-bold text-white disabled:opacity-50"
            style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
          >
            {saving
              ? t('common.saving')
              : count > 0
                ? t('onboarding.startSelected', { count })
                : t('onboarding.start')}
          </button>

          {count === 0 ? (
            <button
              type="button"
              disabled={saving}
              onClick={() => void handleFinish(true)}
              className="yuki-pressable self-center bg-transparent border-0 px-4 py-2 text-[13px] font-medium text-[var(--text-secondary)]"
            >
              {t('onboarding.skip')}
            </button>
          ) : null}
        </div>
      </div>
    </div>
  );
}
