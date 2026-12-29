import { useLocalSearchParams, useRouter } from 'expo-router';
import { useEffect, useMemo, useState } from 'react';
import {
  ActivityIndicator,
  ScrollView,
  StyleSheet,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { BentoCard } from '@/components/glass/bento-card';
import { GlassConfirmModal } from '@/components/glass/glass-modal';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import {
  CalendarMonthPicker,
  MonthDayGridPicker,
} from '@/components/schedules/calendar-picker';
import { WheelTimePicker } from '@/components/schedules/wheel-time-picker';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text, AppTextInput } from '@/components/ui/app-text';
import { AvatarBadge } from '@/components/ui/avatar-badge';
import { GroupedInputRow, SegmentedPills } from '@/components/ui/glass-input';
import { ImeAwareView } from '@/components/ui/ime-provider';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import {
  buildCronExpression,
  formatDayWithWeekday,
  formatIntervalLabel,
  formatWeekday,
  formatWeeklySchedule,
  getSchedulePresets,
  parseCronToPicker,
  parseDateKey,
  WEEKDAYS_MONDAY_FIRST,
  type ScheduleFrequency,
  type SchedulePreset,
} from '@/lib/formatters/chat';
import type { AssistantSchedule } from '@/lib/types/api';
import { useChatAssistants } from '@/stores/chat-store';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii, Typography } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';
import type { TranslationKey } from '@/lib/i18n';

const CARD_PAD = 14;
const CARD_INNER_RADIUS = concentric(Radii.card, CARD_PAD);

const FREQUENCIES = ['daily', 'weekly', 'monthly', 'interval', 'once'] as const;

const MIN_INTERVAL_MINUTES = 10;

function defaultFutureDate(preferred?: Date | null): Date {
  const now = new Date();
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  if (preferred && preferred.getTime() >= today.getTime()) {
    return preferred;
  }
  const tomorrow = new Date(today);
  tomorrow.setDate(today.getDate() + 1);
  return tomorrow;
}

export default function ScheduleEditorScreen() {
  const { t, locale } = useAppTranslation();
  const params = useLocalSearchParams<{
    scheduleId?: string;
    assistantId?: string;
    locked?: string;
    presetId?: string;
    date?: string;
  }>();

  const scheduleId = Array.isArray(params.scheduleId) ? params.scheduleId[0] : params.scheduleId;
  const paramAssistantId = Array.isArray(params.assistantId)
    ? params.assistantId[0]
    : params.assistantId;
  const locked = (Array.isArray(params.locked) ? params.locked[0] : params.locked) === '1';
  const presetId = Array.isArray(params.presetId) ? params.presetId[0] : params.presetId;
  const dateParam = Array.isArray(params.date) ? params.date[0] : params.date;

  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { palette } = useAppTheme();
  const { assistants } = useChatAssistants();

  const activeAssistants = useMemo(
    () => assistants.filter((a) => !a.archived),
    [assistants],
  );

  const presets = getSchedulePresets(t);
  const initialPreset = presets.find((preset) => preset.id === presetId);
  const parsedDateParam = useMemo(() => parseDateKey(dateParam), [dateParam]);

  const [editing, setEditing] = useState<AssistantSchedule | null>(null);
  const [loadingExisting, setLoadingExisting] = useState(Boolean(scheduleId));

  const [selectedAssistantId, setSelectedAssistantId] = useState<string>(
    paramAssistantId || activeAssistants[0]?.id || '',
  );
  const [title, setTitle] = useState(initialPreset?.name ?? '');
  const [prompt, setPrompt] = useState(initialPreset?.prompt ?? '');
  const [frequency, setFrequency] = useState<ScheduleFrequency>(
    initialPreset ? initialPreset.frequency : parsedDateParam ? 'once' : 'daily',
  );
  const [hour, setHour] = useState(initialPreset?.hour ?? 9);
  const [minute, setMinute] = useState(initialPreset?.minute ?? 0);
  const [weekdays, setWeekdays] = useState<number[]>(
    initialPreset?.weekdays ?? [1, 2, 3, 4, 5],
  );
  const [dayOfMonth, setDayOfMonth] = useState(
    parsedDateParam ? parsedDateParam.getDate() : new Date().getDate(),
  );
  const [onceDate, setOnceDate] = useState<Date>(() => defaultFutureDate(parsedDateParam));
  const [intervalText, setIntervalText] = useState('30');
  const intervalMinutes = intervalText ? Number(intervalText) : 0;
  const [loadFailed, setLoadFailed] = useState(false);
  const [reloadTick, setReloadTick] = useState(0);
  const [discardOpen, setDiscardOpen] = useState(false);
  const [formError, setFormError] = useState<TranslationKey | ApiError | null>(null);
  const [saving, setSaving] = useState(false);

  const minSelectableDate = useMemo(() => {
    const now = new Date();
    return new Date(now.getFullYear(), now.getMonth(), now.getDate());
  }, []);

  // 编辑模式：拉取当前定时任务并回填精确时间/日期
  useEffect(() => {
    if (!scheduleId) return;
    let active = true;
    yukiApi
      .listAllSchedules()
      .then((res) => {
        if (!active) return;
        const found = (res.items ?? []).find((s) => s.id === scheduleId);
        if (!found) {
          setLoadFailed(true);
          setFormError('schedule.notFound');
          return;
        }
        setLoadFailed(false);
        setEditing(found);
        setSelectedAssistantId(found.assistantId);
        setTitle(found.name);
        setPrompt(found.promptPayload);
        if (found.scheduleType === 'once') {
          setFrequency('once');
          const d = found.runAt ? new Date(found.runAt) : null;
          if (d && !Number.isNaN(d.getTime())) {
            setOnceDate(new Date(d.getFullYear(), d.getMonth(), d.getDate()));
            setHour(d.getHours());
            setMinute(d.getMinutes());
          }
        } else if (found.scheduleType === 'interval') {
          setFrequency('interval');
          setIntervalText(String(found.intervalMinutes ?? 30));
        } else {
          const parsed = parseCronToPicker(found.cronExpr);
          setFrequency(parsed.frequency);
          setHour(parsed.hour);
          setMinute(parsed.minute);
          setWeekdays(parsed.weekdays);
          setDayOfMonth(parsed.dayOfMonth);
        }
      })
      .catch(() => {
        if (active) {
          setLoadFailed(true);
          setFormError('schedule.loadFailed');
        }
      })
      .finally(() => {
        if (active) setLoadingExisting(false);
      });
    return () => {
      active = false;
    };
  }, [scheduleId, reloadTick]);

  const effectiveAssistantId =
    (locked ? paramAssistantId : '') ||
    editing?.assistantId ||
    selectedAssistantId ||
    activeAssistants[0]?.id ||
    '';

  const applyPreset = (preset: SchedulePreset) => {
    setTitle(preset.name);
    setPrompt(preset.prompt);
    setFrequency(preset.frequency);
    setHour(preset.hour);
    setMinute(preset.minute);
    if (preset.weekdays) {
      setWeekdays(preset.weekdays);
    }
    setFormError(null);
  };

  const toggleWeekday = (day: number) => {
    setWeekdays((prev) => {
      if (prev.includes(day)) {
        return prev.length > 1 ? prev.filter((d) => d !== day) : prev;
      }
      return [...prev, day];
    });
  };

  const scheduleSummary = useMemo(() => {
    const hhmm = `${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}`;
    if (frequency === 'once') {
      return `${formatDayWithWeekday(onceDate, locale)} ${hhmm}`;
    }
    if (frequency === 'interval') {
      return t('schedule.everyInterval', { interval: formatIntervalLabel(intervalMinutes, t) });
    }
    if (frequency === 'daily') {
      return t('schedule.everyDay', { time: hhmm });
    }
    if (frequency === 'monthly') {
      return t('schedule.everyMonth', { day: dayOfMonth, time: hhmm });
    }
    const sorted = [...weekdays].sort((a, b) => a - b);
    return formatWeeklySchedule(sorted, hhmm, t, locale);
  }, [dayOfMonth, frequency, hour, intervalMinutes, locale, minute, onceDate, t, weekdays]);

  const handleSave = async () => {
    if (saving || (scheduleId && !editing)) return;
    if (!effectiveAssistantId) {
      setFormError('schedule.chooseAssistant');
      return;
    }
    if (!title.trim() || !prompt.trim()) {
      setFormError('schedule.nameAndPromptRequired');
      return;
    }
    setFormError(null);

    const timezone =
      editing?.timezone || Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Shanghai';
    let cronExpr: string | undefined;
    let runAtIso: string | undefined;

    if (frequency === 'once') {
      const target = new Date(
        onceDate.getFullYear(),
        onceDate.getMonth(),
        onceDate.getDate(),
        hour,
        minute,
        0,
        0,
      );
      if (target.getTime() <= Date.now() + 60_000) {
        setFormError('schedule.oneMinuteMinimum');
        return;
      }
      runAtIso = target.toISOString();
    } else if (frequency === 'interval') {
      if (!Number.isInteger(intervalMinutes) || intervalMinutes < MIN_INTERVAL_MINUTES) {
        setFormError('schedule.intervalMinimum');
        return;
      }
      if (intervalMinutes > 43200) {
        setFormError('schedule.intervalMaximum');
        return;
      }
    } else {
      cronExpr = buildCronExpression(frequency, hour, minute, weekdays, dayOfMonth);
    }

    setSaving(true);
    try {
      if (editing) {
        await yukiApi.updateSchedule(editing.id, {
          name: title.trim(),
          promptPayload: prompt.trim(),
          cronExpr: editing.scheduleType === 'cron' ? cronExpr : undefined,
          intervalMinutes:
            editing.scheduleType === 'interval' ? intervalMinutes : undefined,
          runAt: editing.scheduleType === 'once' ? runAtIso : undefined,
          timezone,
        });
      } else {
        await yukiApi.createSchedule(effectiveAssistantId, {
          name: title.trim(),
          scheduleType:
            frequency === 'once' ? 'once' : frequency === 'interval' ? 'interval' : 'cron',
          cronExpr: cronExpr,
          intervalMinutes: frequency === 'interval' ? intervalMinutes : undefined,
          runAt: runAtIso,
          timezone,
          promptPayload: prompt.trim(),
          enabled: true,
        });
      }
      router.back();
    } catch (err) {
      setFormError(err instanceof ApiError ? err : 'common.saveFailed');
    } finally {
      setSaving(false);
    }
  };

  const showAssistantPicker = !editing && !locked && activeAssistants.length > 0;
  const allowFrequencySwitch = !editing;

  const hasUnsavedChanges = editing
    ? title !== editing.name || prompt !== editing.promptPayload
    : Boolean(title.trim() || prompt.trim());

  const handleClose = () => {
    if (hasUnsavedChanges && !saving) {
      setDiscardOpen(true);
    } else {
      router.back();
    }
  };

  const topOverlay = (
    <View style={[styles.topBar, { paddingTop: insets.top + 8 }]} pointerEvents="box-none">
      <JellyPressable compact onPress={handleClose}>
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
        <Text style={[styles.titlePillText, { color: palette.text }]}>
          {scheduleId ? t('schedule.edit') : t('schedule.new')}
        </Text>
      </LiquidGlassSurface>

      <JellyPressable compact disabled={saving || loadingExisting} onPress={() => void handleSave()}>
        <LiquidGlassSurface
          variant="island"
          radius={Radii.pill}
          floating
          contentStyle={styles.navCircle}
        >
          {saving ? (
            <ActivityIndicator size="small" color={palette.accent} />
          ) : (
            <AppIcon name="check" size={20} color={palette.accent} />
          )}
        </LiquidGlassSurface>
      </JellyPressable>
    </View>
  );

  return (
    <GlassStage overlay={topOverlay}>
      <ImeAwareView style={styles.flex}>
        {loadingExisting ? (
          <View style={styles.loadingCenter}>
            <ActivityIndicator size="small" color={palette.accent} />
          </View>
        ) : (
          <ScrollView
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{
              paddingTop: insets.top + 68,
              paddingHorizontal: 16,
              paddingBottom: insets.bottom + 40,
              gap: 14,
            }}
          >
            {/* 快捷场景预设（新建时一键套用） */}
            {!scheduleId ? (
              <ScrollView
                horizontal
                showsHorizontalScrollIndicator={false}
                contentContainerStyle={styles.presetStrip}
              >
                {presets.map((preset) => {
                  const active = title === preset.name;
                  return (
                    <JellyPressable
                      key={preset.id}
                      compact
                      onPress={() => applyPreset(preset)}
                    >
                      <View
                        key={active ? 'on' : 'off'}
                        style={[
                          styles.presetChip,
                          {
                            backgroundColor: active ? palette.accentFill : palette.cardSurface,
                          },
                        ]}
                      >
                        <Text
                          style={[
                            styles.presetChipText,
                            { color: active ? '#FFFFFF' : palette.text },
                          ]}
                        >
                          {preset.label}
                        </Text>
                      </View>
                    </JellyPressable>
                  );
                })}
              </ScrollView>
            ) : null}

            {/* 精确时间滚轮 + 频率 + 日历选择主卡 */}
            <BentoCard padding={CARD_PAD} contentStyle={styles.scheduleCardStack}>
              <View style={styles.summaryRow}>
                <Text style={[styles.sectionLabel, { color: palette.textSecondary }]}>
                  {t('schedule.time')}
                </Text>
                <Text style={[styles.summaryValue, { color: palette.accent }]}>
                  {scheduleSummary}
                </Text>
              </View>

              {frequency === 'interval' ? (
                <View style={styles.intervalRow}>
                  <Text style={[styles.sectionLabel, { color: palette.textSecondary }]}>
                    {t('schedule.interval')}
                  </Text>
                  <View style={styles.intervalValueRow}>
                    <AppTextInput
                      value={intervalText}
                      placeholder="30"
                      onChangeText={(text) => {
                        setIntervalText(text.replace(/[^0-9]/g, ''));
                      }}
                      keyboardType="number-pad"
                      maxLength={5}
                      style={[styles.intervalInput, { color: palette.text }]}
                    />
                    <Text style={[styles.intervalUnit, { color: palette.textSecondary }]}>
                      {t('schedule.minutes')}
                    </Text>
                  </View>
                </View>
              ) : (
                <WheelTimePicker
                  hour={hour}
                  minute={minute}
                  onChange={(nextH, nextM) => {
                    setHour(nextH);
                    setMinute(nextM);
                  }}
                />
              )}

              {allowFrequencySwitch ? (
                <SegmentedPills
                  options={FREQUENCIES.map((value) => ({ value, label: t(`schedule.frequency.${value}`) }))}
                  value={frequency}
                  onChange={setFrequency}
                  outerRadius={CARD_INNER_RADIUS}
                />
              ) : null}

              {frequency === 'weekly' ? (
                <View style={styles.weekRow}>
                  {WEEKDAYS_MONDAY_FIRST.map((day) => {
                    const active = weekdays.includes(day);
                    return (
                      <JellyPressable key={day} compact onPress={() => toggleWeekday(day)}>
                        <View
                          key={active ? 'on' : 'off'}
                          style={[
                            styles.dayCircle,
                            { backgroundColor: active ? palette.accentFill : palette.fillSecondary },
                          ]}
                        >
                          <Text
                            style={[
                              styles.dayText,
                              { color: active ? '#FFFFFF' : palette.text },
                            ]}
                          >
                            {formatWeekday(day, true, locale)}
                          </Text>
                        </View>
                      </JellyPressable>
                    );
                  })}
                </View>
              ) : null}

              {frequency === 'monthly' ? (
                <MonthDayGridPicker
                  selectedDay={dayOfMonth}
                  onSelectDay={setDayOfMonth}
                />
              ) : null}

              {frequency === 'once' ? (
                <CalendarMonthPicker
                  selectedDate={onceDate}
                  minDate={minSelectableDate}
                  onSelectDate={setOnceDate}
                />
              ) : null}
            </BentoCard>

            {/* 跨助手选择执行助手 */}
            {showAssistantPicker ? (
              <View style={styles.sectionGroup}>
                <Text style={[styles.groupTitle, { color: palette.textSecondary }]}>
                  {t('schedule.assistant')}
                </Text>
                <ScrollView
                  horizontal
                  showsHorizontalScrollIndicator={false}
                  contentContainerStyle={styles.assistantStrip}
                >
                  {activeAssistants.map((a) => {
                    const active = a.id === effectiveAssistantId;
                    return (
                      <JellyPressable
                        key={a.id}
                        compact
                        onPress={() => setSelectedAssistantId(a.id)}
                      >
                        <View
                          key={active ? 'on' : 'off'}
                          style={[
                            styles.assistantPill,
                            {
                              backgroundColor: active ? palette.accentFill : palette.cardSurface,
                            },
                          ]}
                        >
                          <AvatarBadge name={a.name} seed={a.id} size={24} />
                          <Text
                            numberOfLines={1}
                            style={[
                              styles.assistantPillText,
                              { color: active ? '#FFFFFF' : palette.text },
                            ]}
                          >
                            {a.name}
                          </Text>
                        </View>
                      </JellyPressable>
                    );
                  })}
                </ScrollView>
              </View>
            ) : null}

            {/* 扁平 Inset Grouped 任务内容卡 */}
            <BentoCard padding={0} radius={Radii.card}>
              <GroupedInputRow
                label={t('schedule.name')}
                placeholder={t('schedule.nameHint')}
                value={title}
                onChangeText={setTitle}
              />
              <GroupedInputRow
                label={t('schedule.prompt')}
                placeholder={t('schedule.promptHint')}
                multiline
                value={prompt}
                onChangeText={setPrompt}
                isLast
              />
            </BentoCard>

            {formError ? (
              <Text style={[styles.errorText, { color: palette.danger }]}>
                {typeof formError === 'string' ? t(formError) : formError.message}
              </Text>
            ) : null}

            {scheduleId && loadFailed && !editing ? (
              <JellyPressable
                onPress={() => {
                  setLoadingExisting(true);
                  setLoadFailed(false);
                  setFormError(null);
                  setReloadTick((n) => n + 1);
                }}
              >
                <View style={[styles.saveBtn, { backgroundColor: palette.accentFill }]}>
                  <Text style={styles.saveBtnText}>{t('error.reload')}</Text>
                </View>
              </JellyPressable>
            ) : (
              <JellyPressable
                onPress={() => void handleSave()}
                disabled={saving || (Boolean(scheduleId) && !editing)}
                haptic="medium"
              >
                <View style={[styles.saveBtn, { backgroundColor: palette.accentFill }]}>
                  <Text style={styles.saveBtnText}>
                    {saving ? t('common.saving') : scheduleId ? t('schedule.saveChanges') : t('schedule.save')}
                  </Text>
                </View>
              </JellyPressable>
            )}
          </ScrollView>
        )}
      </ImeAwareView>

      <GlassConfirmModal
        visible={discardOpen}
        title={t('common.discardChangesTitle')}
        message={t('common.discardChangesMessage')}
        confirmText={t('common.discard')}
        cancelText={t('common.keepEditing')}
        onConfirm={() => {
          setDiscardOpen(false);
          router.back();
        }}
        onCancel={() => setDiscardOpen(false)}
      />
    </GlassStage>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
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
  presetStrip: {
    gap: 8,
  },
  presetChip: {
    height: 36,
    paddingHorizontal: 14,
    borderRadius: Radii.pill,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
  presetChipText: {
    fontSize: 13,
    fontWeight: '600',
  },
  scheduleCardStack: {
    gap: 14,
  },
  summaryRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  sectionLabel: {
    fontSize: 13,
    fontWeight: '600',
  },
  summaryValue: {
    fontSize: 14,
    fontWeight: '700',
    ...Typography.tabular,
  },
  intervalRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    minHeight: 44,
  },
  intervalValueRow: {
    flexDirection: 'row',
    alignItems: 'baseline',
    gap: 6,
  },
  intervalInput: {
    minWidth: 64,
    paddingVertical: 0,
    textAlign: 'right',
    fontSize: 22,
    fontWeight: '700',
    ...Typography.tabular,
  },
  intervalUnit: {
    fontSize: 13,
    fontWeight: '600',
  },
  weekRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
  },
  dayCircle: {
    width: 38,
    height: 38,
    borderRadius: 19,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
  dayText: {
    fontSize: 13.5,
    fontWeight: '700',
  },
  sectionGroup: {
    gap: 8,
  },
  groupTitle: {
    fontSize: 13,
    fontWeight: '600',
    marginLeft: 12,
  },
  assistantStrip: {
    gap: 8,
  },
  assistantPill: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingLeft: 6,
    paddingRight: 14,
    height: 38,
    borderRadius: Radii.pill,
    overflow: 'hidden',
  },
  assistantPillText: {
    fontSize: 13.5,
    fontWeight: '600',
    maxWidth: 120,
  },
  errorText: {
    fontSize: 13,
    textAlign: 'center',
  },
  saveBtn: {
    height: 50,
    borderRadius: Radii.control,
    alignItems: 'center',
    justifyContent: 'center',
  },
  saveBtnText: {
    color: '#FFFFFF',
    fontSize: 16,
    fontWeight: '600',
  },
});
