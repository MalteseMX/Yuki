import { useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useState } from 'react';
import {
  ActivityIndicator,
  Pressable,
  RefreshControl,
  ScrollView,
  StyleSheet,
  Switch,
  View,
} from 'react-native';
import ReanimatedSwipeable from 'react-native-gesture-handler/ReanimatedSwipeable';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import { GlassConfirmModal } from '@/components/glass/glass-modal';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { showAppToast } from '@/components/glass/toast-host';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import {
  formatScheduleHuman,
  getSchedulePresets,
  type SchedulePreset,
} from '@/lib/formatters/chat';
import { hapticToggle } from '@/lib/haptics';
import type { AssistantSchedule } from '@/lib/types/api';
import { useAppTheme } from '@/theme/theme-provider';
import { Radii, Typography } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

export default function AssistantSchedulesScreen() {
  const { t, locale } = useAppTranslation();
  const { id } = useLocalSearchParams<{ id: string }>();
  const assistantId = Array.isArray(id) ? id[0] : id;
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { palette } = useAppTheme();

  const [items, setItems] = useState<AssistantSchedule[]>([]);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);

  const [deleteTarget, setDeleteTarget] = useState<AssistantSchedule | null>(null);
  const [deleting, setDeleting] = useState(false);

  const loadList = useCallback(
    async (isRefresh = false) => {
      if (!assistantId) return;
      if (isRefresh) setRefreshing(true);
      try {
        const res = await yukiApi.listSchedules(assistantId);
        setItems(res.items ?? []);
      } catch (err) {
        showAppToast(err instanceof ApiError ? err.message : t('schedule.loadFailed'), 'error');
      } finally {
        setLoading(false);
        setRefreshing(false);
      }
    },
    [assistantId, t],
  );

  useFocusEffect(
    useCallback(() => {
      void loadList(false);
    }, [loadList]),
  );

  const openCreate = (preset?: SchedulePreset) => {
    if (!assistantId) return;
    router.push({
      pathname: '/schedule/editor',
      params: {
        assistantId,
        locked: '1',
        ...(preset ? { presetId: preset.id } : {}),
      },
    });
  };

  const openEdit = (sched: AssistantSchedule) => {
    router.push({
      pathname: '/schedule/editor',
      params: {
        scheduleId: sched.id,
        assistantId: sched.assistantId,
        locked: '1',
      },
    });
  };

  const handleToggleEnabled = async (sched: AssistantSchedule, next: boolean) => {
    hapticToggle(next);
    setItems((prev) => prev.map((s) => (s.id === sched.id ? { ...s, enabled: next } : s)));
    try {
      await yukiApi.updateSchedule(sched.id, { enabled: next });
    } catch {
      setItems((prev) => prev.map((s) => (s.id === sched.id ? { ...s, enabled: !next } : s)));
    }
  };

  const handleDelete = async () => {
    if (!deleteTarget) return;
    setDeleting(true);
    try {
      await yukiApi.deleteSchedule(deleteTarget.id);
      setItems((prev) => prev.filter((s) => s.id !== deleteTarget.id));
      setDeleteTarget(null);
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('common.deleteFailed'), 'error');
    } finally {
      setDeleting(false);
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
          <AppIcon name="back" size={20} color={palette.text} />
        </LiquidGlassSurface>
      </JellyPressable>

      <LiquidGlassSurface
        variant="island"
        radius={Radii.pill}
        floating
        contentStyle={styles.titlePill}
      >
        <Text style={[styles.titlePillText, { color: palette.text }]}>{t('schedule.title')}</Text>
      </LiquidGlassSurface>

      <JellyPressable compact onPress={() => openCreate()}>
        <LiquidGlassSurface
          variant="island"
          radius={Radii.pill}
          floating
          contentStyle={styles.navCircle}
        >
          <AppIcon name="plus" size={20} color={palette.accent} />
        </LiquidGlassSurface>
      </JellyPressable>
    </View>
  );

  return (
    <GlassStage overlay={topOverlay}>
      <ScrollView
        contentContainerStyle={{
          paddingTop: insets.top + 68,
          paddingHorizontal: 16,
          paddingBottom: insets.bottom + 36,
          gap: 12,
          flexGrow: 1,
        }}
        refreshControl={
          <RefreshControl
            refreshing={refreshing}
            onRefresh={() => void loadList(true)}
            tintColor={palette.accent}
          />
        }
      >
        {loading ? (
          <View style={styles.centerPad}>
            <ActivityIndicator size="small" color={palette.accent} />
          </View>
        ) : items.length === 0 ? (
          <View style={styles.emptyBox}>
            <View style={[styles.emptyIcon, { backgroundColor: palette.warningSoft }]}>
              <AppIcon name="clock" size={26} color={palette.warning} />
            </View>
            <Text style={[styles.emptyTitle, { color: palette.text }]}>{t('schedule.empty')}</Text>

            <View style={styles.quickPresetCol}>
              {getSchedulePresets(t).map((preset) => (
                <JellyPressable
                  key={preset.id}
                  onPress={() => openCreate(preset)}
                  style={styles.fullWidth}
                >
                  <View
                    style={[styles.quickPresetRow, { backgroundColor: palette.cardSurface }]}
                  >
                    <View style={styles.quickPresetMeta}>
                      <Text style={[styles.quickPresetTitle, { color: palette.text }]}>
                        {preset.label}
                      </Text>
                      <Text
                        numberOfLines={1}
                        style={[styles.quickPresetSub, { color: palette.textSecondary }]}
                      >
                        {preset.prompt}
                      </Text>
                    </View>
                    <AppIcon name="plus" size={18} color={palette.accent} />
                  </View>
                </JellyPressable>
              ))}
            </View>

            <JellyPressable onPress={() => openCreate()}>
              <View style={[styles.emptyBtn, { backgroundColor: palette.accentFill }]}>
                <Text style={styles.emptyBtnText}>{t('schedule.add')}</Text>
              </View>
            </JellyPressable>
          </View>
        ) : (
          items.map((sched) => (
            <View key={sched.id} style={styles.swipeContainer}>
              <ReanimatedSwipeable
                friction={2}
                overshootLeft={false}
                overshootRight={false}
                renderLeftActions={(_progress, _translation, swipeable) => (
                  <Pressable
                    onPress={() => {
                      swipeable.close();
                      void handleToggleEnabled(sched, !sched.enabled);
                    }}
                    style={[
                      styles.swipeActionLeft,
                      {
                        backgroundColor: sched.enabled
                          ? palette.textTertiary
                          : palette.successFill,
                      },
                    ]}
                  >
                    <AppIcon
                      name={sched.enabled ? 'stop' : 'check'}
                      size={19}
                      color="#FFFFFF"
                    />
                    <Text style={styles.swipeActionText}>
                      {sched.enabled ? t('common.pause') : t('common.enable')}
                    </Text>
                  </Pressable>
                )}
                renderRightActions={(_progress, _translation, swipeable) => (
                  <Pressable
                    onPress={() => {
                      swipeable.close();
                      setDeleteTarget(sched);
                    }}
                    style={[styles.swipeActionRight, { backgroundColor: palette.dangerFill }]}
                  >
                    <AppIcon name="trash" size={19} color="#FFFFFF" />
                    <Text style={styles.swipeActionText}>{t('common.delete')}</Text>
                  </Pressable>
                )}
              >
                <BentoCard padding={14} onPress={() => openEdit(sched)}>
                  <View style={styles.schedTop}>
                    <View style={styles.schedLeft}>
                      <Text
                        style={[
                          styles.schedTime,
                          { color: sched.enabled ? palette.text : palette.textTertiary },
                        ]}
                      >
                        {formatScheduleHuman(sched, t, locale)}
                      </Text>
                      <Text style={[styles.schedName, { color: palette.text }]}>{sched.name}</Text>
                    </View>

                    <Switch
                      value={sched.enabled}
                      onValueChange={(val) => void handleToggleEnabled(sched, val)}
                      trackColor={{ false: palette.fillSubtle, true: palette.success }}
                      thumbColor="#FFFFFF"
                    />
                  </View>

                  <Text
                    numberOfLines={2}
                    style={[styles.schedPayload, { color: palette.textSecondary }]}
                  >
                    {sched.promptPayload}
                  </Text>
                </BentoCard>
              </ReanimatedSwipeable>
            </View>
          ))
        )}
      </ScrollView>

      <GlassConfirmModal
        visible={deleteTarget !== null}
        title={deleteTarget ? t('common.deleteNamed', { name: deleteTarget.name }) : t('schedule.delete')}
        message={t('schedule.deleteMessage')}
        confirmText={t('common.delete')}
        loading={deleting}
        onConfirm={() => void handleDelete()}
        onCancel={() => setDeleteTarget(null)}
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
  centerPad: {
    paddingVertical: 64,
    alignItems: 'center',
  },
  emptyBox: {
    alignItems: 'center',
    gap: 14,
    paddingTop: 32,
  },
  emptyIcon: {
    width: 60,
    height: 60,
    borderRadius: 30,
    alignItems: 'center',
    justifyContent: 'center',
  },
  emptyTitle: {
    fontSize: 16,
    fontWeight: '600',
  },
  quickPresetCol: {
    width: '100%',
    gap: 10,
    marginTop: 4,
  },
  fullWidth: {
    width: '100%',
  },
  quickPresetRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 12,
    paddingHorizontal: 16,
    paddingVertical: 14,
    borderRadius: Radii.card,
  },
  quickPresetMeta: {
    flex: 1,
    gap: 3,
  },
  quickPresetTitle: {
    fontSize: 15,
    fontWeight: '600',
  },
  quickPresetSub: {
    fontSize: 13,
  },
  emptyBtn: {
    height: 44,
    paddingHorizontal: 22,
    borderRadius: Radii.control,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: 4,
  },
  emptyBtnText: {
    color: '#FFFFFF',
    fontSize: 14.5,
    fontWeight: '600',
  },
  swipeContainer: {
    borderRadius: Radii.card,
    overflow: 'hidden',
  },
  swipeActionLeft: {
    width: 78,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 4,
  },
  swipeActionRight: {
    width: 78,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 4,
  },
  swipeActionText: {
    color: '#FFFFFF',
    fontSize: 12,
    fontWeight: '600',
  },
  schedTop: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 12,
  },
  schedLeft: {
    flex: 1,
    gap: 2,
  },
  schedTime: {
    fontSize: 20,
    fontWeight: '700',
    ...Typography.tabular,
  },
  schedName: {
    fontSize: 15,
    fontWeight: '600',
  },
  schedPayload: {
    fontSize: 13.5,
    lineHeight: 19,
    marginTop: 8,
  },
});
