import { useRouter } from 'expo-router';
import { useEffect, useState } from 'react';
import {
  ActivityIndicator,
  ScrollView,
  StyleSheet,
  Switch,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { AvatarBadge } from '@/components/ui/avatar-badge';
import { GroupedInputRow, SegmentedPills } from '@/components/ui/glass-input';
import { ImeAwareView } from '@/components/ui/ime-provider';
import { showAppToast } from '@/components/glass/toast-host';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import {
  getThinkingStyleOptions,
  thinkingStyleToEffort,
  type ThinkingStyle,
} from '@/lib/formatters/chat';
import { hapticToggle } from '@/lib/haptics';
import type { AssistantTemplate, McpServer } from '@/lib/types/api';
import { useChatActions } from '@/stores/chat-store';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';
import type { TranslationKey } from '@/lib/i18n';

const CARD_PAD = 14;
const CARD_INNER_RADIUS = concentric(Radii.card, CARD_PAD);

interface PersonaStarter {
  id: string;
  label: TranslationKey;
  name: TranslationKey;
  bio: TranslationKey;
  prompt: TranslationKey;
  webSearch: boolean;
  thinking: ThinkingStyle;
}

const PERSONA_STARTERS: readonly PersonaStarter[] = [
  {
    id: 'general',
    label: 'assistant.preset.productivityTitle',
    name: 'assistant.preset.productivityName',
    bio: 'assistant.preset.productivityDescription',
    prompt: 'assistant.preset.productivityPrompt',
    webSearch: true,
    thinking: 'balanced',
  },
  {
    id: 'briefing',
    label: 'assistant.preset.newsTitle',
    name: 'assistant.preset.newsName',
    bio: 'assistant.preset.newsDescription',
    prompt: 'assistant.preset.newsPrompt',
    webSearch: true,
    thinking: 'fast',
  },
  {
    id: 'english',
    label: 'assistant.preset.englishTitle',
    name: 'assistant.preset.englishName',
    bio: 'assistant.preset.englishDescription',
    prompt: 'assistant.preset.englishPrompt',
    webSearch: false,
    thinking: 'fast',
  },
  {
    id: 'coder',
    label: 'assistant.preset.codeTitle',
    name: 'assistant.preset.codeName',
    bio: 'assistant.preset.codeDescription',
    prompt: 'assistant.preset.codePrompt',
    webSearch: true,
    thinking: 'deep',
  },
];

export default function NewAssistantScreen() {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const insets = useSafeAreaInsets();
  const router = useRouter();
  const { upsertAssistantLocal } = useChatActions();

  const [templates, setTemplates] = useState<AssistantTemplate[]>([]);
  const [creatingTplId, setCreatingTplId] = useState<string | null>(null);

  const [name, setName] = useState('');
  const [bio, setBio] = useState('');
  const [prompt, setPrompt] = useState('');
  const [thinking, setThinking] = useState<ThinkingStyle>('balanced');
  const [webSearch, setWebSearch] = useState(true);
  const [mcpServers, setMcpServers] = useState<McpServer[]>([]);
  const [selectedMcpIds, setSelectedMcpIds] = useState<string[]>([]);
  const [errorMsg, setErrorMsg] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    Promise.all([
      yukiApi.listTemplates().catch(() => ({ items: [] })),
      yukiApi.listMcpServers().catch(() => ({ items: [] })),
    ]).then(([tplRes, mcpRes]) => {
      const sorted = [...(tplRes.items ?? [])].sort((a, b) => a.sortOrder - b.sortOrder);
      setTemplates(sorted);
      setMcpServers((mcpRes.items ?? []).filter((s) => s.enabled));
    });
  }, []);

  const applyStarter = (starter: PersonaStarter) => {
    setName(t(starter.name));
    setBio(t(starter.bio));
    setPrompt(t(starter.prompt));
    setWebSearch(starter.webSearch);
    setThinking(starter.thinking);
    setErrorMsg('');
  };

  const handleQuickCreateTemplate = async (tpl: AssistantTemplate) => {
    if (creatingTplId) return;
    setCreatingTplId(tpl.id);
    try {
      const created = await yukiApi.createAssistant({ templateId: tpl.id });
      upsertAssistantLocal(created);
      router.replace({ pathname: '/chat/[id]', params: { id: created.id } });
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : t('assistant.addFailed');
      setErrorMsg(msg);
      showAppToast(msg, 'error');
    } finally {
      setCreatingTplId(null);
    }
  };

  const toggleMcp = (id: string) => {
    setSelectedMcpIds((prev) =>
      prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id],
    );
  };

  const handleCreate = async () => {
    if (!name.trim()) {
      setErrorMsg(t('assistant.chooseName'));
      return;
    }
    setErrorMsg('');
    setSaving(true);
    try {
      const created = await yukiApi.createAssistant({
        name: name.trim(),
        bio: bio.trim(),
        systemPrompt: prompt.trim() || undefined,
        modelConfig: {
          reasoningEffort: thinkingStyleToEffort(thinking),
        },
        toolConfig: {
          tavilyEnabled: webSearch,
          mcpIds: selectedMcpIds,
          reviewPolicy: 'default',
        },
      });
      upsertAssistantLocal(created);
      router.replace({ pathname: '/chat/[id]', params: { id: created.id } });
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : t('assistant.createFailed'));
    } finally {
      setSaving(false);
    }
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
          <AppIcon name="close" size={20} color={palette.text} />
        </LiquidGlassSurface>
      </JellyPressable>

      <LiquidGlassSurface
        variant="island"
        radius={Radii.pill}
        floating
        contentStyle={styles.titlePill}
      >
        <Text style={[styles.titlePillText, { color: palette.text }]}>{t('assistant.new')}</Text>
      </LiquidGlassSurface>

      <View style={styles.navPlaceholder} />
    </View>
  );

  return (
    <GlassStage overlay={topOverlay}>
      <ImeAwareView style={styles.flex}>
        <ScrollView
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={{
            paddingTop: insets.top + 68,
            paddingHorizontal: 16,
            paddingBottom: insets.bottom + 36,
            gap: 14,
          }}
        >
          {/* 若管理后台配置了精选模板，置于顶部一键添加 */}
          {templates.length > 0 ? (
            <View style={styles.sectionGroup}>
              <Text style={[styles.sectionHeader, { color: palette.textSecondary }]}>
                {t('assistant.templates')}
              </Text>
              <ScrollView
                horizontal
                showsHorizontalScrollIndicator={false}
                contentContainerStyle={styles.templateStrip}
              >
                {templates.map((tpl) => {
                  const busy = creatingTplId === tpl.id;
                  return (
                    <BentoCard
                      key={tpl.id}
                      padding={14}
                      radius={Radii.card}
                      style={styles.templateCard}
                      contentStyle={styles.templateInner}
                      onPress={() => void handleQuickCreateTemplate(tpl)}
                    >
                      <View style={styles.templateTop}>
                        <AvatarBadge
                          name={tpl.name}
                          seed={tpl.id}
                          imageUrl={tpl.avatarUrl || null}
                          size={42}
                        />
                        {busy ? (
                          <ActivityIndicator size="small" color={palette.accent} />
                        ) : (
                          <AppIcon name="plus" size={18} color={palette.accent} />
                        )}
                      </View>
                      <Text numberOfLines={1} style={[styles.tplName, { color: palette.text }]}>
                        {tpl.name}
                      </Text>
                      <Text
                        numberOfLines={2}
                        style={[styles.tplBio, { color: palette.textSecondary }]}
                      >
                        {tpl.bio || t('assistant.startFromTemplate')}
                      </Text>
                    </BentoCard>
                  );
                })}
              </ScrollView>
            </View>
          ) : null}

          {/* 快捷人设灵感（一键填入，随时可改） */}
          <View style={styles.sectionGroup}>
            <Text style={[styles.sectionHeader, { color: palette.textSecondary }]}>
              {t('assistant.inspiration')}
            </Text>
            <ScrollView
              horizontal
              showsHorizontalScrollIndicator={false}
              contentContainerStyle={styles.starterStrip}
            >
              {PERSONA_STARTERS.map((starter) => {
                const active = name === t(starter.name);
                return (
                  <JellyPressable
                    key={starter.id}
                    compact
                    onPress={() => applyStarter(starter)}
                  >
                    <View
                      key={active ? 'on' : 'off'}
                      style={[
                        styles.starterChip,
                        {
                          backgroundColor: active ? palette.accentFill : palette.cardSurface,
                        },
                      ]}
                    >
                      <Text
                        style={[
                          styles.starterChipText,
                          { color: active ? '#FFFFFF' : palette.text },
                        ]}
                      >
                        {t(starter.label)}
                      </Text>
                    </View>
                  </JellyPressable>
                );
              })}
            </ScrollView>
          </View>

          <BentoCard padding={0} radius={Radii.card}>
            <GroupedInputRow
              label={t('assistant.name')}
              placeholder={t('assistant.nameHint')}
              value={name}
              onChangeText={setName}
            />
            <GroupedInputRow
              label={t('assistant.description')}
              placeholder={t('assistant.descriptionHint')}
              value={bio}
              onChangeText={setBio}
            />
            <GroupedInputRow
              label={t('assistant.personality')}
              placeholder={t('assistant.personalityHint')}
              multiline
              value={prompt}
              onChangeText={setPrompt}
              isLast
            />
          </BentoCard>

          <BentoCard padding={CARD_PAD} contentStyle={styles.cardStack}>
            <View style={styles.rowBetween}>
              <Text style={[styles.rowLabel, { color: palette.text }]}>{t('assistant.webSearch')}</Text>
              <Switch
                value={webSearch}
                onValueChange={(val) => {
                  hapticToggle(val);
                  setWebSearch(val);
                }}
                trackColor={{ false: palette.fillSubtle, true: palette.success }}
                thumbColor="#FFFFFF"
              />
            </View>

            <View style={styles.styleBlock}>
              <Text style={[styles.subLabel, { color: palette.textSecondary }]}>{t('assistant.thinking')}</Text>
              <SegmentedPills
                options={getThinkingStyleOptions(t)}
                value={thinking}
                onChange={setThinking}
                outerRadius={CARD_INNER_RADIUS}
              />
            </View>
          </BentoCard>

          {mcpServers.length > 0 ? (
            <View style={styles.sectionGroup}>
              <Text style={[styles.sectionHeader, { color: palette.textSecondary }]}>
                {t('mcp.enable')}
              </Text>
              <BentoCard padding={0} radius={Radii.card} contentStyle={styles.mcpListInner}>
                {mcpServers.map((srv) => {
                  const selected = selectedMcpIds.includes(srv.id);
                  return (
                    <JellyPressable key={srv.id} onPress={() => toggleMcp(srv.id)}>
                      <View style={styles.mcpRow}>
                        <AppIcon
                          name="extension"
                          size={18}
                          color={selected ? palette.accent : palette.textSecondary}
                        />
                        <Text
                          numberOfLines={1}
                          style={[styles.mcpRowText, { color: palette.text }]}
                        >
                          {srv.name}
                        </Text>
                        {selected ? (
                          <AppIcon name="check" size={18} color={palette.accent} />
                        ) : null}
                      </View>
                    </JellyPressable>
                  );
                })}
              </BentoCard>
            </View>
          ) : null}

          {errorMsg ? (
            <Text style={[styles.errorText, { color: palette.danger }]}>{errorMsg}</Text>
          ) : null}

          <JellyPressable
            onPress={() => void handleCreate()}
            disabled={saving}
            haptic="medium"
            style={styles.submitWrap}
          >
            <View style={[styles.submitBtn, { backgroundColor: palette.accentFill }]}>
              <Text style={styles.submitText}>{saving ? t('assistant.creating') : t('assistant.createAndChat')}</Text>
            </View>
          </JellyPressable>
        </ScrollView>
      </ImeAwareView>
    </GlassStage>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  topBar: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    paddingHorizontal: 14,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    zIndex: 20,
  },
  navCircle: {
    width: 44,
    height: 44,
    alignItems: 'center',
    justifyContent: 'center',
  },
  navPlaceholder: {
    width: 44,
  },
  titlePill: {
    paddingHorizontal: 18,
    height: 40,
    alignItems: 'center',
    justifyContent: 'center',
  },
  titlePillText: {
    fontSize: 15,
    fontWeight: '700',
  },
  sectionGroup: {
    gap: 8,
  },
  sectionHeader: {
    fontSize: 13,
    fontWeight: '600',
    marginLeft: 12,
  },
  templateStrip: {
    gap: 10,
  },
  templateCard: {
    width: 158,
  },
  templateInner: {
    minHeight: 132,
    justifyContent: 'space-between',
    gap: 6,
  },
  templateTop: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    justifyContent: 'space-between',
  },
  tplName: {
    fontSize: 15,
    fontWeight: '700',
    marginTop: 4,
  },
  tplBio: {
    fontSize: 12,
    lineHeight: 17,
  },
  starterStrip: {
    gap: 8,
  },
  starterChip: {
    height: 36,
    paddingHorizontal: 14,
    borderRadius: Radii.pill,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
  starterChipText: {
    fontSize: 13.5,
    fontWeight: '600',
  },
  cardStack: {
    gap: 16,
  },
  rowBetween: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  rowLabel: {
    fontSize: 15.5,
    fontWeight: '600',
  },
  subLabel: {
    fontSize: 12.5,
    fontWeight: '600',
    marginBottom: 8,
  },
  styleBlock: {
    gap: 0,
  },
  mcpListInner: {
    paddingVertical: 4,
  },
  mcpRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 16,
    height: 50,
  },
  mcpRowText: {
    flex: 1,
    fontSize: 15.5,
    fontWeight: '500',
  },
  errorText: {
    fontSize: 13,
    textAlign: 'center',
  },
  submitWrap: {
    marginTop: 4,
  },
  submitBtn: {
    height: 50,
    borderRadius: Radii.control,
    alignItems: 'center',
    justifyContent: 'center',
  },
  submitText: {
    color: '#FFFFFF',
    fontSize: 16,
    fontWeight: '600',
  },
});
