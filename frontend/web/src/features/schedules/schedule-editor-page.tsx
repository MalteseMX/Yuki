import {
  ApiError,
  buildCronExpression,
  concentric,
  formatDayWithWeekday,
  formatIntervalLabel,
  formatWeekday,
  formatWeeklySchedule,
  getSchedulePresets,
  parseCronToPicker,
  parseDateKey,
  Radii,
  WEEKDAYS_MONDAY_FIRST,
  type AssistantSchedule,
  type ScheduleFrequency,
  type SchedulePreset,
  type TranslationKey,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router';
import { yukiApi } from '@/adapters/api.ts';
import { GlassConfirmModal } from '@/components/glass/glass-modal.tsx';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import {
  CalendarMonthPicker,
  MonthDayGridPicker,
} from '@/components/schedules/calendar-picker.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { GroupedInputRow, SegmentedPills } from '@/components/ui/glass-input.tsx';
import { useChat } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const CARD_PAD = 14;
const CARD_INNER_RADIUS = concentric(Radii.card, CARD_PAD);
const MIN_INTERVAL_MINUTES = 10;

const HOURS = Array.from({ length: 24 }, (_, i) => i);
const MINUTES = Array.from({ length: 60 }, (_, i) => i);
const QUICK_TIMES = [
  { label: '08:00', hour: 8, minute: 0 },
  { label: '09:00', hour: 9, minute: 0 },
  { label: '12:00', hour: 12, minute: 0 },
  { label: '18:00', hour: 18, minute: 0 },
  { label: '21:00', hour: 21, minute: 0 },
] as const;

function defaultFutureDate(preferred?: Date | null): Date {
  const now = new Date();
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  if (preferred && preferred.getTime() >= today.getTime()) return preferred;
  const tomorrow = new Date(today);
  tomorrow.setDate(today.getDate() + 1);
  return tomorrow;
}

/**
 * 1:1 Web mirror of frontend/app/src/app/schedule/editor.tsx
 */
export function ScheduleEditorPage() {
  const { t, locale } = useAppTranslation();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const { assistants } = useChat();

  const scheduleId = params.get('scheduleId') || undefined;
  const paramAssistantId = params.get('assistantId') || undefined;
  const locked = params.get('locked') === '1';
  const presetId = params.get('presetId') || undefined;
  const dateParam = params.get('date') || undefined;

  const activeAssistants = useMemo(
    () => assistants.filter((a) => !a.archived),
    [assistants],
  );
  const presets = getSchedulePresets(t);
  const initialPreset = presets.find((p) => p.id === presetId);
  const parsedDateParam = useMemo(() => parseDateKey(dateParam), [dateParam]);

  const [editing, setEditing] = useState<AssistantSchedule | null>(null);
  const [loadingExisting, setLoadingExisting] = useState(Boolean(scheduleId));

  const [selectedAssistantId, setSelectedAssistantId] = useState(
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
  const [discardOpen, setDiscardOpen] = useState(false);
  const [formError, setFormError] = useState<TranslationKey | ApiError | null>(null);
  const [saving, setSaving] = useState(false);

  const intervalMinutes = intervalText ? Number(intervalText) : 0;

  const minSelectableDate = useMemo(() => {
    const now = new Date();
    return new Date(now.getFullYear(), now.getMonth(), now.getDate());
  }, []);

  useEffect(() => {
    if (!scheduleId) return;
    let active = true;
    yukiApi
      .listAllSchedules()
      .then((res) => {
        if (!active) return;
        const found = (res.items ?? []).find((s) => s.id === scheduleId);
        if (!found) {
          setFormError('schedule.notFound');
          return;
        }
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
        if (active) setFormError('schedule.loadFailed');
      })
      .finally(() => {
        if (active) setLoadingExisting(false);
      });
    return () => {
      active = false;
    };
  }, [scheduleId]);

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
    if (preset.weekdays) setWeekdays(preset.weekdays);
    setFormError(null);
  };

  const toggleWeekday = (day: number) => {
    setWeekdays((prev) => {
      if (prev.includes(day)) return prev.length > 1 ? prev.filter((d) => d !== day) : prev;
      return [...prev, day];
    });
  };

  const scheduleSummary = useMemo(() => {
    const hhmm = `${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}`;
    if (frequency === 'once') return `${formatDayWithWeekday(onceDate, locale)} ${hhmm}`;
    if (frequency === 'interval') {
      return t('schedule.everyInterval', {
        interval: formatIntervalLabel(intervalMinutes || 10, t),
      });
    }
    if (frequency === 'daily') return t('schedule.everyDay', { time: hhmm });
    if (frequency === 'monthly') return t('schedule.everyMonth', { day: dayOfMonth, time: hhmm });
    return formatWeeklySchedule([...weekdays].sort((a, b) => a - b), hhmm, t, locale);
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
          intervalMinutes: editing.scheduleType === 'interval' ? intervalMinutes : undefined,
          runAt: editing.scheduleType === 'once' ? runAtIso : undefined,
          timezone,
        });
      } else {
        await yukiApi.createSchedule(effectiveAssistantId, {
          name: title.trim(),
          scheduleType:
            frequency === 'once' ? 'once' : frequency === 'interval' ? 'interval' : 'cron',
          cronExpr,
          intervalMinutes: frequency === 'interval' ? intervalMinutes : undefined,
          runAt: runAtIso,
          timezone,
          promptPayload: prompt.trim(),
          enabled: true,
        });
      }
      navigate(-1);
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
    if (hasUnsavedChanges && !saving) setDiscardOpen(true);
    else navigate(-1);
  };

  const frequencyOptions: readonly { value: ScheduleFrequency; label: string }[] = [
    { value: 'daily', label: t('schedule.frequency.daily') },
    { value: 'weekly', label: t('schedule.frequency.weekly') },
    { value: 'monthly', label: t('schedule.frequency.monthly') },
    { value: 'interval', label: t('schedule.frequency.interval') },
    { value: 'once', label: t('schedule.frequency.once') },
  ];

  const errorMessage =
    formError instanceof ApiError ? formError.message : formError ? t(formError) : null;

  return (
    <div className="relative flex h-full flex-col bg-[var(--canvas-base)]">
      <FloatingTopBar
        left={
          <FloatingNavCircle onClick={handleClose} ariaLabel={t('common.cancel')} size={44}>
            <AppIcon name="close" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
        center={scheduleId ? t('schedule.edit') : t('schedule.new')}
        right={
          <FloatingNavCircle
            onClick={() => void handleSave()}
            disabled={saving || loadingExisting}
            ariaLabel={t('common.save')}
            size={44}
          >
            {saving ? (
              <Loader2 className="size-4 animate-spin text-[var(--accent)]" />
            ) : (
              <AppIcon name="check" size={20} color="var(--accent)" />
            )}
          </FloatingNavCircle>
        }
      />

      {loadingExisting ? (
        <div className="flex flex-1 items-center justify-center">
          <Loader2 className="size-6 animate-spin text-[var(--accent)]" />
        </div>
      ) : (
        <div className="min-h-0 flex-1 overflow-y-auto px-4 pt-[68px] pb-9">
          <div className="mx-auto flex w-full max-w-[560px] flex-col gap-3.5">
            {/* Quick presets strip on create */}
            {!editing ? (
              <div className="flex gap-2 overflow-x-auto pb-0.5">
                {presets.map((p) => (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() => applyPreset(p)}
                    className="yuki-pressable flex h-[34px] shrink-0 items-center rounded-full border-0 bg-[var(--card-surface)] px-3.5 text-[13px] font-semibold text-[var(--text-primary)]"
                  >
                    {p.label}
                  </button>
                ))}
              </div>
            ) : null}

            {/* Assistant picker */}
            {showAssistantPicker ? (
              <div className="flex flex-col gap-2">
                <p className="ml-3 text-[13px] font-semibold text-[var(--text-secondary)]">
                  {t('chat.assistant')}
                </p>
                <div className="flex gap-2 overflow-x-auto pb-0.5">
                  {activeAssistants.map((a) => {
                    const active = effectiveAssistantId === a.id;
                    return (
                      <button
                        key={a.id}
                        type="button"
                        onClick={() => setSelectedAssistantId(a.id)}
                        className="yuki-pressable flex h-[36px] shrink-0 items-center gap-1.5 rounded-full border-0 pr-3.5 pl-1.5 text-[13px] font-semibold"
                        style={{
                          backgroundColor: active ? 'var(--accent)' : 'var(--card-surface)',
                          color: active ? '#FFFFFF' : 'var(--text-primary)',
                        }}
                      >
                        <AvatarBadge name={a.name} seed={a.id} assetId={a.avatarAssetId} size={24} />
                        <span>{a.name}</span>
                      </button>
                    );
                  })}
                </div>
              </div>
            ) : null}

            {/* Live summary BentoCard */}
            <BentoCard padding={CARD_PAD} contentClassName="flex items-center gap-3">
              <div
                className="flex size-10 shrink-0 items-center justify-center"
                style={{
                  borderRadius: CARD_INNER_RADIUS,
                  backgroundColor: 'var(--accent-soft)',
                }}
              >
                <AppIcon name="clock" size={20} color="var(--accent)" />
              </div>
              <div className="min-w-0 flex-1">
                <p className="tabular-nums text-[17px] font-bold text-[var(--text-primary)]">
                  {scheduleSummary}
                </p>
              </div>
            </BentoCard>

            {/* Frequency + Time/Date card */}
            <BentoCard padding={CARD_PAD} contentClassName="flex flex-col gap-4">
              {allowFrequencySwitch ? (
                <SegmentedPills
                  options={frequencyOptions}
                  value={frequency}
                  onChange={setFrequency}
                  outerRadius={CARD_INNER_RADIUS}
                />
              ) : null}

              {frequency === 'interval' ? (
                <div className="flex flex-col gap-2">
                  <label className="text-[13px] font-semibold text-[var(--text-secondary)]">
                    {t('schedule.interval')} ({t('schedule.minutes')})
                  </label>
                  <div className="flex items-center gap-2">
                    <input
                      type="number"
                      min={10}
                      max={43200}
                      value={intervalText}
                      onChange={(e) => setIntervalText(e.target.value)}
                      className="tabular-nums h-[44px] w-32 rounded-[12px] border-0 bg-[var(--fill-secondary)] px-3.5 text-[18px] font-bold text-[var(--text-primary)] focus:outline-none"
                    />
                    <div className="flex flex-wrap gap-1.5">
                      {[15, 30, 60, 120, 360].map((m) => (
                        <button
                          key={m}
                          type="button"
                          onClick={() => setIntervalText(String(m))}
                          className="yuki-pressable h-[32px] rounded-full border-0 px-3 text-[12.5px] font-semibold"
                          style={{
                            backgroundColor:
                              intervalMinutes === m ? 'var(--accent)' : 'var(--fill-secondary)',
                            color: intervalMinutes === m ? '#FFFFFF' : 'var(--text-secondary)',
                          }}
                        >
                          {formatIntervalLabel(m, t)}
                        </button>
                      ))}
                    </div>
                  </div>
                </div>
              ) : (
                <>
                  {/* Time picker matching WheelTimePicker quick times + clean selectors */}
                  <div className="flex flex-col gap-3">
                    <div className="flex items-center justify-center gap-3 py-1">
                      <select
                        aria-label={t('schedule.time')}
                        value={hour}
                        onChange={(e) => setHour(Number(e.target.value))}
                        className="tabular-nums h-[54px] w-[84px] cursor-pointer rounded-[14px] border-0 bg-[var(--fill-secondary)] text-center text-[26px] font-bold text-[var(--text-primary)] focus:outline-none"
                      >
                        {HOURS.map((h) => (
                          <option key={h} value={h}>
                            {String(h).padStart(2, '0')}
                          </option>
                        ))}
                      </select>
                      <span className="text-[24px] font-bold text-[var(--text-tertiary)]">:</span>
                      <select
                        aria-label={t('schedule.minutes')}
                        value={minute}
                        onChange={(e) => setMinute(Number(e.target.value))}
                        className="tabular-nums h-[54px] w-[84px] cursor-pointer rounded-[14px] border-0 bg-[var(--fill-secondary)] text-center text-[26px] font-bold text-[var(--text-primary)] focus:outline-none"
                      >
                        {MINUTES.map((m) => (
                          <option key={m} value={m}>
                            {String(m).padStart(2, '0')}
                          </option>
                        ))}
                      </select>
                    </div>

                    <div className="flex flex-wrap justify-center gap-1.5">
                      {QUICK_TIMES.map((qt) => {
                        const active = hour === qt.hour && minute === qt.minute;
                        return (
                          <button
                            key={qt.label}
                            type="button"
                            onClick={() => {
                              setHour(qt.hour);
                              setMinute(qt.minute);
                            }}
                            className="yuki-pressable tabular-nums h-[30px] rounded-full border-0 px-3 text-[12.5px] font-semibold"
                            style={{
                              backgroundColor: active
                                ? 'var(--accent-soft)'
                                : 'var(--fill-secondary)',
                              color: active ? 'var(--accent)' : 'var(--text-secondary)',
                            }}
                          >
                            {qt.label}
                          </button>
                        );
                      })}
                    </div>
                  </div>

                  {frequency === 'weekly' ? (
                    <div className="grid grid-cols-7 gap-1.5">
                      {WEEKDAYS_MONDAY_FIRST.map((day) => {
                        const active = weekdays.includes(day);
                        return (
                          <button
                            key={day}
                            type="button"
                            onClick={() => toggleWeekday(day)}
                            className="yuki-pressable flex h-[38px] items-center justify-center rounded-full border-0 text-[13px] font-semibold"
                            style={{
                              backgroundColor: active ? 'var(--accent)' : 'var(--fill-secondary)',
                              color: active ? '#FFFFFF' : 'var(--text-primary)',
                            }}
                          >
                            {formatWeekday(day, true, locale)}
                          </button>
                        );
                      })}
                    </div>
                  ) : null}

                  {frequency === 'monthly' ? (
                    <MonthDayGridPicker selectedDay={dayOfMonth} onSelectDay={setDayOfMonth} />
                  ) : null}

                  {frequency === 'once' ? (
                    <CalendarMonthPicker
                      selectedDate={onceDate}
                      minDate={minSelectableDate}
                      onSelectDate={setOnceDate}
                    />
                  ) : null}
                </>
              )}
            </BentoCard>

            {/* Title & prompt grouped BentoCard */}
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

            {errorMessage ? (
              <p className="text-center text-[13px] text-[var(--danger)]">{errorMessage}</p>
            ) : null}

            <button
              type="button"
              disabled={saving}
              onClick={() => void handleSave()}
              className="yuki-pressable mt-1 flex h-[50px] w-full items-center justify-center border-0 text-[16px] font-semibold text-white disabled:opacity-50"
              style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent)' }}
            >
              {saving ? t('common.saving') : t('common.save')}
            </button>
          </div>
        </div>
      )}

      <GlassConfirmModal
        visible={discardOpen}
        title={t('common.discardChangesTitle')}
        message={t('common.discardChangesMessage')}
        confirmText={t('common.discard')}
        cancelText={t('common.keepEditing')}
        onConfirm={() => {
          setDiscardOpen(false);
          navigate(-1);
        }}
        onCancel={() => setDiscardOpen(false)}
      />
    </div>
  );
}
