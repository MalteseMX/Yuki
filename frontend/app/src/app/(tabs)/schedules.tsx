import { useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useMemo, useState } from 'react';
import {
  ActivityIndicator,
  Pressable,
  RefreshControl,
  ScrollView,
  StyleSheet,
  Switch,
  useWindowDimensions,
  View,
} from 'react-native';
import ReanimatedSwipeable from 'react-native-gesture-handler/ReanimatedSwipeable';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import { DOCK_RESERVED_HEIGHT } from '@/components/glass/floating-island-dock';
import { GlassConfirmModal } from '@/components/glass/glass-modal';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { CalendarMonthPicker } from '@/components/schedules/calendar-picker';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { AvatarBadge } from '@/components/ui/avatar-badge';
import { SegmentedPills } from '@/components/ui/glass-input';
import { showAppToast } from '@/components/glass/toast-host';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import {
  doesScheduleFireOnDate,
  formatDayWithWeekday,
  formatScheduleHuman,
  getSchedulePresets,
  toDateKey,
  type SchedulePreset,
} from '@/lib/formatters/chat';
import { hapticToggle } from '@/lib/haptics';
import type { Assistant, AssistantSchedule } from '@/lib/types/api';
import { useChatAssistants } from '@/stores/chat-store';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii, Typography, YUKI_LAYOUT } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

type ScheduleViewMode = 'calendar' | 'list';

export default function GlobalSchedulesScreen() {
  const { t, locale } = useAppTranslation();
  const viewModeOptions: { value: ScheduleViewMode; label: string }[] = [
    { value: 'calendar', label: t('schedule.calendar') },
    { value: 'list', label: t('schedule.list') },
  ];
  const { palette } = useAppTheme();
  const insets = useSafeAreaInsets();
  const { width } = useWindowDimensions();
  const isRegular = width >= YUKI_LAYOUT.splitBreakpointPx;
  const router = useRouter();
  const { assistants } = useChatAssistants();

  const activeAssistants = useMemo(
    () => assistants.filter((a) => !a.archived),
    [assistants],
  );

  const assistantMap = useMemo(() => {
    const map = new Map<string, Assistant>();
    for (const a of activeAssistants) {
      map.set(a.id, a);
    }
    return map;
  }, [activeAssistants]);

  const [items, setItems] = useState<AssistantSchedule[]>([]);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [viewMode, setViewMode] = useState<ScheduleViewMode>('calendar');
  const [filterAssistantId, setFilterAssistantId] = useState<string>('all');

  const [selectedDate, setSelectedDate] = useState<Date>(() => {
    const now = new Date();
    return new Date(now.getFullYear(), now.getMonth(), now.getDate());
  });
  const [calendarYear, setCalendarYear] = useState(() => new Date().getFullYear());
  const [calendarMonth, setCalendarMonth] = useState(() => new Date().getMonth());

  const [deleteTarget, setDeleteTarget] = useState<AssistantSchedule | null>(null);
  const [deleting, setDeleting] = useState(false);

  const loadAll = useCallback(async (isRefresh = false) => {
    if (isRefresh) setRefreshing(true);
    try {
      const res = await yukiApi.listAllSchedules();
      setItems(res.items ?? []);
    } catch {
      // ignore
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  }, []);

  useFocusEffect(
    useCallback(() => {
      void loadAll(false);
    }, [loadAll]),
  );

  const assistantScopedItems = useMemo(() => {
    const base =
      filterAssistantId === 'all'
        ? items
        : items.filter((s) => s.assistantId === filterAssistantId);
    return [...base].sort((a, b) => {
      if (a.enabled !== b.enabled) return a.enabled ? -1 : 1;
      return b.createdAt.localeCompare(a.createdAt);
    });
  }, [items, filterAssistantId]);

  const markedDateKeys = useMemo(() => {
    const set = new Set<string>();
    const activeScheds = assistantScopedItems.filter((s) => s.enabled);
    if (activeScheds.length === 0) return set;

    const daysInMonth = new Date(calendarYear, calendarMonth + 1, 0).getDate();
    for (let day = 1; day <= daysInMonth; day += 1) {
      const d = new Date(calendarYear, calendarMonth, day);
      if (activeScheds.some((s) => doesScheduleFireOnDate(s, d))) {
        set.add(toDateKey(d));
      }
    }
    return set;
  }, [assistantScopedItems, calendarMonth, calendarYear]);

  const displayedItems = useMemo(() => {
    if (viewMode === 'list') return assistantScopedItems;
    return assistantScopedItems.filter((s) => doesScheduleFireOnDate(s, selectedDate));
  }, [assistantScopedItems, selectedDate, viewMode]);

  const enabledCount = useMemo(
    () => items.filter((s) => s.enabled).length,
    [items],
  );

  const defaultCreateAssistantId =
    filterAssistantId !== 'all' ? filterAssistantId : activeAssistants[0]?.id;

  const openCreate = (preset?: SchedulePreset) => {
    const today = new Date();
    const todayStart = new Date(today.getFullYear(), today.getMonth(), today.getDate());
    const useDateParam =
      !preset &&
      viewMode === 'calendar' &&
      selectedDate.getTime() >= todayStart.getTime() &&
      toDateKey(selectedDate) !== toDateKey(todayStart);

    router.push({
      pathname: '/schedule/editor',
      params: {
        assistantId: defaultCreateAssistantId,
        ...(preset ? { presetId: preset.id } : {}),
        ...(useDateParam ? { date: toDateKey(selectedDate) } : {}),
      },
    });
  };

  const openEdit = (sched: AssistantSchedule) => {
    router.push({
      pathname: '/schedule/editor',
      params: {
        scheduleId: sched.id,
        assistantId: sched.assistantId,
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

  const renderScheduleCard = (sched: AssistantSchedule) => {
    const owner = assistantMap.get(sched.assistantId);
    return (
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
                  backgroundColor: sched.enabled ? palette.textTertiary : palette.successFill,
                },
              ]}
            >
              <AppIcon name={sched.enabled ? 'stop' : 'check'} size={19} color="#FFFFFF" />
              <Text style={styles.swipeActionText}>{sched.enabled ? t('common.pause') : t('common.enable')}</Text>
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
                <Text numberOfLines={1} style={[styles.schedName, { color: palette.text }]}>
                  {sched.name}
                </Text>
              </View>

              <Switch
                value={sched.enabled}
                onValueChange={(val) => void handleToggleEnabled(sched, val)}
                trackColor={{ false: palette.fillSubtle, true: palette.successFill }}
                thumbColor="#FFFFFF"
              />
            </View>

            <Text
              numberOfLines={2}
              style={[styles.schedPayload, { color: palette.textSecondary }]}
            >
              {sched.promptPayload}
            </Text>

            {owner ? (
              <View style={styles.cardFooter}>
                <JellyPressable
                  compact
                  onPress={() =>
                    router.push({ pathname: '/chat/[id]', params: { id: owner.id } })
                  }
                >
                  <View
                    style={[styles.ownerChip, { backgroundColor: palette.fillSecondary }]}
                  >
                    <AvatarBadge name={owner.name} seed={owner.id} size={18} />
                    <Text
                      numberOfLines={1}
                      style={[styles.ownerName, { color: palette.textSecondary }]}
                    >
                      {owner.name}
                    </Text>
                    <AppIcon name="chevron-right" size={12} color={palette.textTertiary} />
                  </View>
                </JellyPressable>
              </View>
            ) : null}
          </BentoCard>
        </ReanimatedSwipeable>
      </View>
    );
  };

  return (
    <View style={styles.container}>
      <ScrollView
        contentContainerStyle={{
          paddingTop: isRegular ? 12 : insets.top + 12,
          paddingHorizontal: 16,
          paddingBottom: isRegular
            ? Math.max(insets.bottom, 16) + 12
            : insets.bottom + DOCK_RESERVED_HEIGHT + 24,
          gap: 12,
          flexGrow: 1,
        }}
        refreshControl={
          <RefreshControl
            refreshing={refreshing}
            onRefresh={() => void loadAll(true)}
            tintColor={palette.accent}
          />
        }
      >
        {/* 顶栏标题 + 活跃计数 + 全屏新建入口 */}
        <View style={styles.topRow}>
          <View style={styles.titleCluster}>
            <Text style={[styles.screenTitle, { color: palette.text }]}>{t('tabs.schedules')}</Text>
            {enabledCount > 0 ? (
              <View style={[styles.countChip, { backgroundColor: palette.accentSoft }]}>
                <Text style={[styles.countChipText, { color: palette.accent }]}>
                  {t('schedule.active')} {enabledCount}
                </Text>
              </View>
            ) : null}
          </View>

          {activeAssistants.length > 0 ? (
            <JellyPressable compact accessibilityLabel={t('schedule.new')} onPress={() => openCreate()}>
              <View style={[styles.addBtn, { backgroundColor: palette.cardSurface }]}>
                <AppIcon name="plus" size={20} color={palette.accent} />
              </View>
            </JellyPressable>
          ) : null}
        </View>

        {activeAssistants.length > 0 ? (
          <SegmentedPills
            options={viewModeOptions}
            value={viewMode}
            onChange={setViewMode}
            outerRadius={Radii.control}
          />
        ) : null}

        {/* 按助手快速筛选条 */}
        {activeAssistants.length > 1 ? (
          <ScrollView
            horizontal
            showsHorizontalScrollIndicator={false}
            contentContainerStyle={styles.filterStrip}
          >
            <JellyPressable compact onPress={() => setFilterAssistantId('all')}>
              <View
                key={filterAssistantId === 'all' ? 'all-on' : 'all-off'}
                style={[
                  styles.filterChip,
                  {
                    backgroundColor:
                      filterAssistantId === 'all' ? palette.accentFill : palette.cardSurface,
                  },
                ]}
              >
                <Text
                  style={[
                    styles.filterChipText,
                    { color: filterAssistantId === 'all' ? '#FFFFFF' : palette.text },
                  ]}
                >
                  {t('schedule.all', { count: items.length })}
                </Text>
              </View>
            </JellyPressable>

            {activeAssistants.map((a) => {
              const active = filterAssistantId === a.id;
              const count = items.filter((s) => s.assistantId === a.id).length;
              return (
                <JellyPressable
                  key={a.id}
                  compact
                  onPress={() => setFilterAssistantId(a.id)}
                >
                  <View
                    key={active ? 'on' : 'off'}
                    style={[
                      styles.filterAssistantChip,
                      { backgroundColor: active ? palette.accentFill : palette.cardSurface },
                    ]}
                  >
                    <AvatarBadge name={a.name} seed={a.id} size={22} />
                    <Text
                      numberOfLines={1}
                      style={[
                        styles.filterChipText,
                        { color: active ? '#FFFFFF' : palette.text },
                      ]}
                    >
                      {a.name}
                      {count > 0 ? ` · ${count}` : ''}
                    </Text>
                  </View>
                </JellyPressable>
              );
            })}
          </ScrollView>
        ) : null}

        {loading ? (
          <View style={styles.centerPad}>
            <ActivityIndicator size="small" color={palette.accent} />
          </View>
        ) : activeAssistants.length === 0 ? (
          <View style={styles.emptyBox}>
            <View style={[styles.emptyIcon, { backgroundColor: palette.warningSoft }]}>
              <AppIcon name="clock" size={28} color={palette.warning} />
            </View>
            <Text style={[styles.emptyTitle, { color: palette.text }]}>{t('assistant.createRequired')}</Text>
            <JellyPressable onPress={() => router.push('/assistant/new')}>
              <View style={[styles.emptyPrimaryBtn, { backgroundColor: palette.accentFill }]}>
                <Text style={styles.emptyPrimaryText}>{t('assistant.create')}</Text>
              </View>
            </JellyPressable>
          </View>
        ) : (
          <>
            {/* 日历视图卡片 */}
            {viewMode === 'calendar' ? (
              <BentoCard padding={14}>
                <CalendarMonthPicker
                  selectedDate={selectedDate}
                  markedDateKeys={markedDateKeys}
                  onSelectDate={setSelectedDate}
                  onMonthChange={(y, m) => {
                    setCalendarYear(y);
                    setCalendarMonth(m);
                  }}
                />
              </BentoCard>
            ) : null}

            {viewMode === 'calendar' ? (
              <View style={styles.daySectionHeader}>
                <Text style={[styles.daySectionTitle, { color: palette.textSecondary }]}>
                  {formatDayWithWeekday(selectedDate, locale)}
                </Text>
                <JellyPressable compact onPress={() => openCreate()}>
                  <Text style={[styles.dayAddLink, { color: palette.accent }]}>{t('schedule.newShort')}</Text>
                </JellyPressable>
              </View>
            ) : null}

            {displayedItems.length === 0 ? (
              assistantScopedItems.length === 0 ? (
                <View style={styles.emptyBoxCompact}>
                  <Text style={[styles.emptyTitle, { color: palette.text }]}>{t('schedule.empty')}</Text>
                  <View style={styles.quickPresetCol}>
                    {getSchedulePresets(t).map((preset) => (
                      <JellyPressable
                        key={preset.id}
                        onPress={() => openCreate(preset)}
                        style={styles.fullWidth}
                      >
                        <View
                          style={[
                            styles.quickPresetRow,
                            { backgroundColor: palette.cardSurface },
                          ]}
                        >
                          <View style={styles.quickPresetMeta}>
                            <Text style={[styles.quickPresetTitle, { color: palette.text }]}>
                              {preset.label}
                            </Text>
                            <Text
                              numberOfLines={1}
                              style={[
                                styles.quickPresetSub,
                                { color: palette.textSecondary },
                              ]}
                            >
                              {preset.prompt}
                            </Text>
                          </View>
                          <AppIcon name="plus" size={18} color={palette.accent} />
                        </View>
                      </JellyPressable>
                    ))}
                  </View>
                </View>
              ) : (
                <View style={styles.dayEmptyBox}>
                  <Text style={[styles.dayEmptyText, { color: palette.textSecondary }]}>
                    {t('schedule.emptyDate')}
                  </Text>
                </View>
              )
            ) : (
              displayedItems.map(renderScheduleCard)
            )}
          </>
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
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1 },
  topRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: 2,
  },
  titleCluster: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
  },
  screenTitle: {
    fontSize: 30,
    fontWeight: '700',
    letterSpacing: -0.5,
  },
  countChip: {
    paddingHorizontal: 10,
    paddingVertical: 4,
    borderRadius: Radii.pill,
  },
  countChipText: {
    fontSize: 12,
    fontWeight: '600',
    ...Typography.tabular,
  },
  addBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  filterStrip: {
    gap: 8,
    paddingVertical: 2,
  },
  filterChip: {
    minHeight: 36,
    paddingHorizontal: 14,
    paddingVertical: 6,
    borderRadius: Radii.pill,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
  filterAssistantChip: {
    minHeight: 36,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    paddingLeft: 6,
    paddingRight: 12,
    paddingVertical: 6,
    borderRadius: Radii.pill,
    overflow: 'hidden',
  },
  filterChipText: {
    fontSize: 13,
    fontWeight: '600',
    maxWidth: 110,
  },
  centerPad: {
    paddingVertical: 64,
    alignItems: 'center',
  },
  emptyBox: {
    alignItems: 'center',
    gap: 14,
    paddingTop: 52,
  },
  emptyBoxCompact: {
    alignItems: 'center',
    gap: 12,
    paddingTop: 12,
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
  daySectionHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 6,
    marginTop: 2,
  },
  daySectionTitle: {
    fontSize: 13.5,
    fontWeight: '600',
  },
  dayAddLink: {
    fontSize: 13.5,
    fontWeight: '600',
  },
  dayEmptyBox: {
    paddingVertical: 28,
    alignItems: 'center',
  },
  dayEmptyText: {
    fontSize: 14,
  },
  quickPresetCol: {
    width: '100%',
    gap: 10,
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
  emptyPrimaryBtn: {
    height: 44,
    paddingHorizontal: 22,
    borderRadius: Radii.control,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: 4,
  },
  emptyPrimaryText: {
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
    fontSize: 21,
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
  cardFooter: {
    flexDirection: 'row',
    alignItems: 'center',
    marginTop: 10,
  },
  ownerChip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    paddingLeft: 4,
    paddingRight: 8,
    paddingVertical: 4,
    borderRadius: concentric(Radii.card, 14),
  },
  ownerName: {
    fontSize: 12,
    fontWeight: '600',
    maxWidth: 130,
  },
});
