import { useRouter } from 'expo-router';
import { useEffect, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { yukiApi } from '@/lib/api/yuki';
import { getInterestCards, resolveInterestColors } from '@/lib/constants/interests';
import { hapticConfirm, hapticSegment } from '@/lib/haptics';
import type { InterestTopic } from '@/lib/types/api';
import { useAuth } from '@/stores/auth-store';
import { useChatActions } from '@/stores/chat-store';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

const CARD_RADIUS = Radii.card;
const CARD_PAD = 14;
const ICON_RADIUS = concentric(CARD_RADIUS, CARD_PAD);

export default function InterestOnboardingScreen() {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const insets = useSafeAreaInsets();
  const router = useRouter();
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
        if (active && res.items?.length) {
          setRemoteTopics(res.items);
        }
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, []);

  const toggleTopic = (id: string) => {
    hapticSegment();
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
    hapticConfirm();
    setSaving(true);
    let starterId: string | null = null;
    try {
      await updateProfile({
        settings: {
          interests: skip ? [] : selected,
          onboardingCompleted: true,
        },
      });
      starterId = await ensureStarterAssistant();
    } catch {
      // 网络波动时不阻塞用户进入主界面，后续可在「我的」中随时调整
    } finally {
      setSaving(false);
      router.replace('/(tabs)');
      if (starterId) {
        const targetId = starterId;
        setTimeout(() => {
          router.push({ pathname: '/chat/[id]', params: { id: targetId } });
        }, 0);
      }
    }
  };

  const count = selected.length;

  return (
    <GlassStage>
      <View style={styles.root}>
        <ScrollView
          showsVerticalScrollIndicator={false}
          contentContainerStyle={[
            styles.scrollContent,
            {
              paddingTop: insets.top + 28,
              paddingBottom: insets.bottom + 140,
            },
          ]}
        >
          <View style={styles.headerBlock}>
            <Text style={[styles.title, { color: palette.text }]}>{t('onboarding.title')}</Text>
            <Text style={[styles.subtitle, { color: palette.textSecondary }]}>
              {t('onboarding.description')}
            </Text>
          </View>

          <View style={styles.grid}>
            {topics.map((topic) => {
              const isSelected = selected.includes(topic.id);
              const tone = resolveInterestColors(palette, topic.tone);

              return (
                <View key={topic.id} style={styles.gridCell}>
                  <JellyPressable
                    haptic="none"
                    onPress={() => toggleTopic(topic.id)}
                    style={styles.cardPress}
                  >
                    <View
                      key={`${topic.id}-${isSelected ? 'on' : 'off'}`}
                      style={[
                        styles.topicCard,
                        {
                          backgroundColor: isSelected ? palette.accentFill : palette.cardSurface,
                        },
                      ]}
                    >
                      <View style={styles.cardTopRow}>
                        <View
                          style={[
                            styles.iconBadge,
                            {
                              backgroundColor: isSelected
                                ? 'rgba(255, 255, 255, 0.22)'
                                : tone.soft,
                            },
                          ]}
                        >
                          <AppIcon
                            name={topic.icon}
                            size={18}
                            color={isSelected ? '#FFFFFF' : tone.solid}
                          />
                        </View>

                        <View
                          style={[
                            styles.checkDot,
                            {
                              backgroundColor: isSelected ? '#FFFFFF' : palette.fillSecondary,
                            },
                          ]}
                        >
                          {isSelected ? (
                            <AppIcon name="check" size={13} color={palette.accent} />
                          ) : null}
                        </View>
                      </View>

                      <Text
                        numberOfLines={1}
                        style={[
                          styles.cardTitle,
                          { color: isSelected ? '#FFFFFF' : palette.text },
                        ]}
                      >
                        {topic.label}
                      </Text>

                      <Text
                        numberOfLines={2}
                        style={[
                          styles.cardSub,
                          {
                            color: isSelected
                              ? 'rgba(255, 255, 255, 0.84)'
                              : palette.textSecondary,
                          },
                        ]}
                      >
                        {topic.subtitle}
                      </Text>
                    </View>
                  </JellyPressable>
                </View>
              );
            })}
          </View>
        </ScrollView>

        <View
          style={[
            styles.footer,
            {
              backgroundColor: palette.canvasBase,
              paddingBottom: Math.max(insets.bottom, 16) + 8,
            },
          ]}
        >
          <JellyPressable
            disabled={saving}
            onPress={() => void handleFinish(false)}
            haptic="none"
          >
            <View style={[styles.primaryBtn, { backgroundColor: palette.accentFill }]}>
              <Text style={styles.primaryBtnText}>
                {saving
                  ? t('common.saving')
                  : count > 0
                    ? t('onboarding.startSelected', { count })
                    : t('onboarding.start')}
              </Text>
            </View>
          </JellyPressable>

          {count === 0 ? (
            <JellyPressable
              disabled={saving}
              onPress={() => void handleFinish(true)}
              style={styles.skipBtn}
            >
              <Text style={[styles.skipText, { color: palette.textSecondary }]}>{t('onboarding.skip')}</Text>
            </JellyPressable>
          ) : null}
        </View>
      </View>
    </GlassStage>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
  },
  scrollContent: {
    paddingHorizontal: 16,
    gap: 22,
  },
  headerBlock: {
    gap: 8,
    paddingHorizontal: 4,
  },
  title: {
    fontSize: 26,
    fontWeight: '700',
    letterSpacing: -0.5,
  },
  subtitle: {
    fontSize: 14.5,
    lineHeight: 21,
  },
  grid: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    marginHorizontal: -6,
  },
  gridCell: {
    width: '50%',
    padding: 6,
  },
  cardPress: {
    width: '100%',
  },
  topicCard: {
    borderRadius: CARD_RADIUS,
    padding: CARD_PAD,
    minHeight: 122,
    gap: 6,
    overflow: 'hidden',
  },
  cardTopRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: 4,
  },
  iconBadge: {
    width: 34,
    height: 34,
    borderRadius: ICON_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  checkDot: {
    width: 22,
    height: 22,
    borderRadius: 11,
    alignItems: 'center',
    justifyContent: 'center',
  },
  cardTitle: {
    fontSize: 15.5,
    fontWeight: '700',
  },
  cardSub: {
    fontSize: 12,
    lineHeight: 16.5,
  },
  footer: {
    position: 'absolute',
    left: 0,
    right: 0,
    bottom: 0,
    paddingHorizontal: 16,
    paddingTop: 12,
    gap: 6,
  },
  primaryBtn: {
    height: 52,
    borderRadius: Radii.control,
    alignItems: 'center',
    justifyContent: 'center',
  },
  primaryBtnText: {
    color: '#FFFFFF',
    fontSize: 16,
    fontWeight: '700',
  },
  skipBtn: {
    alignSelf: 'center',
    paddingVertical: 8,
    paddingHorizontal: 16,
  },
  skipText: {
    fontSize: 14,
    fontWeight: '500',
  },
});
