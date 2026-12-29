import { useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useState } from 'react';
import {
  ActivityIndicator,
  ScrollView,
  StyleSheet,
  Switch,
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
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { AvatarBadge } from '@/components/ui/avatar-badge';
import { showAppToast } from '@/components/glass/toast-host';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { hapticToggle } from '@/lib/haptics';
import type { McpServer } from '@/lib/types/api';
import { useChatActions, useChatAssistants } from '@/stores/chat-store';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii, Typography } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

const CARD_PAD = 14;
const TILE_ICON_RADIUS = concentric(Radii.card, CARD_PAD);

export default function AssistantDetailScreen() {
  const { t } = useAppTranslation();
  const { id } = useLocalSearchParams<{ id: string }>();
  const assistantId = Array.isArray(id) ? id[0] : id;
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { palette } = useAppTheme();
  const { assistants } = useChatAssistants();
  const { upsertAssistantLocal, removeAssistantLocal } = useChatActions();

  const [scheduleCount, setScheduleCount] = useState<number>(0);
  const [webhookCount, setWebhookCount] = useState<number>(0);
  const [mcpServers, setMcpServers] = useState<McpServer[]>([]);
  const [mcpSheetOpen, setMcpSheetOpen] = useState(false);
  const [savingMcp, setSavingMcp] = useState(false);
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [loadFailed, setLoadFailed] = useState(false);
  const [reloadTick, setReloadTick] = useState(0);

  const assistant = assistants.find((a) => a.id === assistantId);

  useFocusEffect(
    useCallback(() => {
      if (!assistantId) return;
      let active = true;
      void reloadTick;

      Promise.all([
        yukiApi.getAssistant(assistantId).catch(() => null),
        yukiApi.listSchedules(assistantId).catch(() => ({ items: [] })),
        yukiApi.listWebhooks(assistantId).catch(() => ({ items: [] })),
        yukiApi.listMcpServers().catch(() => ({ items: [] })),
      ]).then(([asst, schedRes, webhookRes, mcpRes]) => {
        if (!active) return;
        if (asst) {
          setLoadFailed(false);
          upsertAssistantLocal(asst);
        } else {
          setLoadFailed(true);
        }
        const activeScheds = (schedRes.items ?? []).filter((s) => s.enabled).length;
        setScheduleCount(activeScheds);
        const activeWebhooks = (webhookRes.items ?? []).filter(
          (w) => w.enabled && !w.disabledByAdmin,
        ).length;
        setWebhookCount(activeWebhooks);
        setMcpServers(mcpRes.items ?? []);
      });

      return () => {
        active = false;
      };
    }, [assistantId, reloadTick, upsertAssistantLocal]),
  );

  const handleTogglePin = async () => {
    if (!assistant) return;
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, { pinned: !assistant.pinned });
      upsertAssistantLocal(updated);
    } catch {
      // ignore
    }
  };

  const handleToggleWebSearch = async (next: boolean) => {
    if (!assistant) return;
    hapticToggle(next);
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, {
        toolConfig: { ...assistant.toolConfig, tavilyEnabled: next },
      });
      upsertAssistantLocal(updated);
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.saveFailed'), 'error');
    }
  };

  const handleToggleMcpBinding = async (serverId: string) => {
    if (!assistant || savingMcp) return;
    const current = assistant.toolConfig?.mcpIds ?? [];
    const nextIds = current.includes(serverId)
      ? current.filter((x) => x !== serverId)
      : [...current, serverId];
    setSavingMcp(true);
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, {
        toolConfig: { ...assistant.toolConfig, mcpIds: nextIds },
      });
      upsertAssistantLocal(updated);
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.saveFailed'), 'error');
    } finally {
      setSavingMcp(false);
    }
  };

  const handleDelete = async () => {
    if (!assistant) return;
    setDeleting(true);
    try {
      await yukiApi.deleteAssistant(assistant.id);
      removeAssistantLocal(assistant.id);
      setDeleteOpen(false);
      router.replace('/(tabs)');
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.deleteFailed'), 'error');
    } finally {
      setDeleting(false);
    }
  };

  const handleOpenBrowser = () => {
    if (!assistantId) return;
    router.push({ pathname: '/assistant/[id]/browser', params: { id: assistantId } });
  };

  const boundMcpIds = assistant?.toolConfig?.mcpIds ?? [];
  const enabledMcpServers = mcpServers.filter((s) => s.enabled);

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
        <Text style={[styles.titlePillText, { color: palette.text }]}>{t('assistant.details')}</Text>
      </LiquidGlassSurface>

      <JellyPressable
        compact
        onPress={() => {
          if (assistantId) {
            router.push({ pathname: '/assistant/[id]/edit', params: { id: assistantId } });
          }
        }}
      >
        <LiquidGlassSurface
          variant="island"
          radius={Radii.pill}
          floating
          contentStyle={styles.navCircle}
        >
          <AppIcon name="edit" size={18} color={palette.accent} />
        </LiquidGlassSurface>
      </JellyPressable>
    </View>
  );

  return (
    <GlassStage overlay={topOverlay}>
      {!assistant ? (
        <View style={styles.loadingCenter}>
          {loadFailed ? (
            <View style={styles.heroCenter}>
              <Text style={[styles.heroBio, { color: palette.textSecondary }]}>
                {t('assistant.loadFailed')}
              </Text>
              <JellyPressable
                onPress={() => {
                  setLoadFailed(false);
                  setReloadTick((n) => n + 1);
                }}
              >
                <View
                  style={{
                    backgroundColor: palette.accentFill,
                    paddingHorizontal: 22,
                    height: 44,
                    borderRadius: Radii.control,
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <Text style={{ color: '#FFFFFF', fontSize: 14.5, fontWeight: '600' }}>
                    {t('error.reload')}
                  </Text>
                </View>
              </JellyPressable>
            </View>
          ) : (
            <ActivityIndicator size="small" color={palette.accent} />
          )}
        </View>
      ) : (
        <ScrollView
          contentContainerStyle={{
            paddingTop: insets.top + 72,
            paddingHorizontal: 16,
            paddingBottom: insets.bottom + 36,
            gap: 14,
          }}
        >
          {/* 联系人头像与简介直接落于纯净画布（零卡片嵌套） */}
          <View style={styles.heroCenter}>
            <AvatarBadge
              name={assistant.name}
              seed={assistant.id}
              assetId={assistant.avatarAssetId}
              size={82}
            />
            <Text style={[styles.heroName, { color: palette.text }]}>{assistant.name}</Text>
            {assistant.bio ? (
              <Text style={[styles.heroBio, { color: palette.textSecondary }]}>
                {assistant.bio}
              </Text>
            ) : null}
          </View>

          {/* 3 个平级一层动作磁贴直接落于画布 */}
          <View style={styles.quickRow}>
            <BentoCard
              padding={12}
              radius={Radii.card}
              style={styles.quickItem}
              contentStyle={styles.quickTile}
              onPress={() => {
                if (router.canGoBack()) {
                  router.back();
                } else {
                  router.replace({ pathname: '/chat/[id]', params: { id: assistant.id } });
                }
              }}
            >
              <AppIcon name="chat-filled" size={20} color={palette.accent} />
              <Text style={[styles.quickLabel, { color: palette.accent }]}>{t('assistant.send')}</Text>
            </BentoCard>

            <BentoCard
              padding={12}
              radius={Radii.card}
              style={styles.quickItem}
              contentStyle={styles.quickTile}
              onPress={() => void handleTogglePin()}
            >
              <AppIcon
                name={assistant.pinned ? 'pin-filled' : 'pin'}
                size={20}
                color={assistant.pinned ? palette.accent : palette.text}
              />
              <Text
                style={[
                  styles.quickLabel,
                  { color: assistant.pinned ? palette.accent : palette.text },
                ]}
              >
                {assistant.pinned ? t('chats.pinned') : t('chats.pin')}
              </Text>
            </BentoCard>

            <BentoCard
              padding={12}
              radius={Radii.card}
              style={styles.quickItem}
              contentStyle={styles.quickTile}
              onPress={() =>
                router.push({ pathname: '/assistant/[id]/edit', params: { id: assistant.id } })
              }
            >
              <AppIcon name="edit" size={20} color={palette.text} />
              <Text style={[styles.quickLabel, { color: palette.text }]}>{t('assistant.settings')}</Text>
            </BentoCard>
          </View>

          {/* Bento 第一行：定时任务 + MCP 扩展 */}
          <View style={styles.bentoRow}>
            <View style={styles.bentoHalf}>
              <BentoCard
                padding={CARD_PAD}
                onPress={() =>
                  router.push({
                    pathname: '/assistant/[id]/schedules',
                    params: { id: assistant.id },
                  })
                }
                contentStyle={styles.squareTile}
              >
                <View style={[styles.tileIconBox, { backgroundColor: palette.warningSoft }]}>
                  <AppIcon name="clock" size={20} color={palette.warning} />
                </View>
                <View>
                  <Text style={[styles.tileMetric, { color: palette.text }]}>{scheduleCount}</Text>
                  <Text style={[styles.tileTitle, { color: palette.textSecondary }]}>{t('schedule.title')}</Text>
                </View>
              </BentoCard>
            </View>

            <View style={styles.bentoHalf}>
              <BentoCard
                padding={CARD_PAD}
                onPress={() => setMcpSheetOpen(true)}
                contentStyle={styles.squareTile}
              >
                <View style={[styles.tileIconBox, { backgroundColor: palette.purpleSoft }]}>
                  <AppIcon name="extension" size={20} color={palette.purple} />
                </View>
                <View>
                  <Text style={[styles.tileMetric, { color: palette.text }]}>
                    {boundMcpIds.length}
                  </Text>
                  <Text style={[styles.tileTitle, { color: palette.textSecondary }]}>{t('mcp.extensions')}</Text>
                </View>
              </BentoCard>
            </View>
          </View>

          {/* Bento 第二行：联网搜索开关 + 助手记忆 */}
          <View style={styles.bentoRow}>
            <View style={styles.bentoHalf}>
              <BentoCard padding={CARD_PAD} contentStyle={styles.squareTile}>
                <View style={styles.switchHeader}>
                  <View style={[styles.tileIconBox, { backgroundColor: palette.accentSoft }]}>
                    <AppIcon name="globe" size={20} color={palette.accent} />
                  </View>
                  <Switch
                    value={Boolean(assistant.toolConfig?.tavilyEnabled)}
                    onValueChange={(val) => void handleToggleWebSearch(val)}
                    trackColor={{ false: palette.fillSubtle, true: palette.success }}
                    thumbColor="#FFFFFF"
                  />
                </View>
                <Text style={[styles.tileTitleStrong, { color: palette.text }]}>{t('assistant.webSearch')}</Text>
              </BentoCard>
            </View>

            <View style={styles.bentoHalf}>
              <BentoCard
                padding={CARD_PAD}
                onPress={() =>
                  router.push({
                    pathname: '/assistant/[id]/memory',
                    params: { id: assistant.id },
                  })
                }
                contentStyle={styles.squareTile}
              >
                <View style={[styles.tileIconBox, { backgroundColor: palette.successSoft }]}>
                  <AppIcon name="brain" size={20} color={palette.success} />
                </View>
                <View style={styles.memoryFooter}>
                  <Text style={[styles.tileTitleStrong, { color: palette.text }]}>{t('assistant.memory')}</Text>
                  <AppIcon name="chevron-right" size={16} color={palette.textTertiary} />
                </View>
              </BentoCard>
            </View>
          </View>

          {/* Bento 第三行：入站 Webhook + 浏览器沙箱 */}
          <View style={styles.bentoRow}>
            <View style={styles.bentoHalf}>
              <BentoCard
                padding={CARD_PAD}
                onPress={() =>
                  router.push({
                    pathname: '/assistant/[id]/webhooks',
                    params: { id: assistant.id },
                  })
                }
                contentStyle={styles.squareTile}
              >
                <View style={[styles.tileIconBox, { backgroundColor: palette.accentSoft }]}>
                  <AppIcon name="link" size={20} color={palette.accent} />
                </View>
                <View>
                  <Text style={[styles.tileMetric, { color: palette.text }]}>{webhookCount}</Text>
                  <Text style={[styles.tileTitle, { color: palette.textSecondary }]}>
                    {t('webhook.title')}
                  </Text>
                </View>
              </BentoCard>
            </View>

            <View style={styles.bentoHalf}>
              <BentoCard
                padding={CARD_PAD}
                onPress={handleOpenBrowser}
                contentStyle={styles.squareTile}
              >
                <View style={[styles.tileIconBox, { backgroundColor: palette.accentSoft }]}>
                  <AppIcon name="browser" size={20} color={palette.accent} />
                </View>
                <View style={styles.memoryFooter}>
                  <Text style={[styles.tileTitleStrong, { color: palette.text }]}>
                    {t('assistant.browser')}
                  </Text>
                  <AppIcon name="chevron-right" size={16} color={palette.textTertiary} />
                </View>
              </BentoCard>
            </View>
          </View>

          {/* 底部危险动作卡 */}
          <BentoCard padding={0} radius={Radii.card}>
            <JellyPressable onPress={() => setDeleteOpen(true)}>
              <View style={styles.actionRow}>
                <AppIcon name="trash" size={18} color={palette.danger} />
                <Text style={[styles.actionRowText, { color: palette.danger }]}>{t('assistant.delete')}</Text>
              </View>
            </JellyPressable>
          </BentoCard>
        </ScrollView>
      )}

      <GlassModal
        visible={mcpSheetOpen}
        onClose={() => setMcpSheetOpen(false)}
        position="bottom"
      >
        <View style={styles.sheetBox}>
          <Text style={[styles.sheetTitle, { color: palette.text }]}>{t('mcp.extensions')}</Text>

          {enabledMcpServers.length === 0 ? (
            <View style={styles.emptyMcp}>
              <Text style={[styles.emptyMcpText, { color: palette.textSecondary }]}>
                {t('mcp.noneAvailable')}
              </Text>
              <JellyPressable
                onPress={() => {
                  setMcpSheetOpen(false);
                  router.push('/mcp');
                }}
                style={styles.fullWidth}
              >
                <View style={[styles.goMcpBtn, { backgroundColor: palette.accentFill }]}>
                  <Text style={styles.goMcpText}>{t('mcp.goAdd')}</Text>
                </View>
              </JellyPressable>
            </View>
          ) : (
            <>
              <View style={styles.mcpList}>
                {enabledMcpServers.map((srv) => {
                  const active = boundMcpIds.includes(srv.id);
                  return (
                    <JellyPressable
                      key={srv.id}
                      onPress={() => void handleToggleMcpBinding(srv.id)}
                      disabled={savingMcp}
                    >
                      <View style={styles.mcpRow}>
                        <AppIcon
                          name="extension"
                          size={18}
                          color={active ? palette.accent : palette.textSecondary}
                        />
                        <Text
                          numberOfLines={1}
                          style={[styles.mcpRowName, { color: palette.text }]}
                        >
                          {srv.name}
                        </Text>
                        {active ? <AppIcon name="check" size={18} color={palette.accent} /> : null}
                      </View>
                    </JellyPressable>
                  );
                })}
              </View>

              <JellyPressable
                onPress={() => {
                  setMcpSheetOpen(false);
                  router.push('/mcp');
                }}
              >
                <View style={styles.manageMcpLink}>
                  <Text style={[styles.manageMcpText, { color: palette.accent }]}>
                    {t('mcp.manageAll')}
                  </Text>
                </View>
              </JellyPressable>
            </>
          )}
        </View>
      </GlassModal>

      <GlassConfirmModal
        visible={deleteOpen}
        title={assistant ? t('common.deleteNamed', { name: assistant.name }) : t('assistant.delete')}
        message={t('assistant.deleteMessage')}
        confirmText={t('common.delete')}
        loading={deleting}
        onConfirm={() => void handleDelete()}
        onCancel={() => setDeleteOpen(false)}
      />
    </GlassStage>
  );
}

const styles = StyleSheet.create({
  loadingCenter: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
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
  heroCenter: {
    alignItems: 'center',
    gap: 6,
    paddingVertical: 8,
  },
  heroName: {
    fontSize: 23,
    fontWeight: '700',
    marginTop: 6,
    letterSpacing: -0.3,
  },
  heroBio: {
    fontSize: 14,
    textAlign: 'center',
    lineHeight: 20,
    paddingHorizontal: 12,
  },
  quickRow: {
    flexDirection: 'row',
    gap: 10,
  },
  quickItem: {
    flex: 1,
  },
  quickTile: {
    height: 62,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 5,
  },
  quickLabel: {
    fontSize: 12.5,
    fontWeight: '600',
  },
  bentoRow: {
    flexDirection: 'row',
    gap: 12,
  },
  bentoHalf: {
    flex: 1,
  },
  squareTile: {
    minHeight: 128,
    justifyContent: 'space-between',
  },
  tileIconBox: {
    width: 40,
    height: 40,
    borderRadius: TILE_ICON_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  tileMetric: {
    fontSize: 28,
    fontWeight: '700',
    ...Typography.tabular,
  },
  tileTitle: {
    fontSize: 13,
    fontWeight: '600',
    marginTop: 2,
  },
  tileTitleStrong: {
    fontSize: 15,
    fontWeight: '700',
  },
  browserTile: {
    justifyContent: 'center',
  },
  browserText: {
    flex: 1,
    gap: 2,
  },
  browserHint: {
    fontSize: 12.5,
    fontWeight: '500',
  },
  switchHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  memoryFooter: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  actionRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 16,
    height: 50,
  },
  actionRowText: {
    fontSize: 15.5,
    fontWeight: '500',
  },
  sheetBox: {
    paddingTop: 2,
  },
  sheetTitle: {
    fontSize: 17,
    fontWeight: '700',
    textAlign: 'center',
    paddingBottom: 10,
  },
  mcpList: {
    gap: 2,
  },
  emptyMcp: {
    alignItems: 'center',
    gap: 14,
    paddingTop: 8,
  },
  emptyMcpText: {
    fontSize: 14,
  },
  fullWidth: {
    width: '100%',
  },
  goMcpBtn: {
    height: 46,
    borderRadius: MODAL_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  goMcpText: {
    color: '#FFFFFF',
    fontSize: 15,
    fontWeight: '600',
  },
  mcpRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 4,
    height: 50,
  },
  mcpRowName: {
    flex: 1,
    fontSize: 15.5,
    fontWeight: '500',
  },
  manageMcpLink: {
    alignItems: 'center',
    paddingTop: 12,
    paddingBottom: 2,
  },
  manageMcpText: {
    fontSize: 14.5,
    fontWeight: '600',
  },
});
