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
import { useEffect, useId, useMemo, useState, type KeyboardEvent, type WheelEvent } from 'react';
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
import { useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const CARD_PAD = 14;
const CARD_INNER_RADIUS = concentric(Radii.card, CARD_PAD);
const MIN_INTERVAL_MINUTES = 10;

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

function TimeWheelColumn({
  value,
  max,
  unitLabel,
  ariaLabel,
  onChange,
}: {
  value: number;
  max: number;
  unitLabel: string;
  ariaLabel: string;
  onChange: (next: number) => void;
}) {
  const prevVal = (value - 1 + max) % max;
  const nextVal = (value + 1) % max;
  const step = (delta: number) => onChange((value + delta + max) % max);

  const handleWheel = (e: WheelEvent<HTMLDivElement>) => {
    e.preventDefault();
    step(e.deltaY > 0 ? 1 : -1);
  };

  const handleKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.key === 'ArrowUp') {
      e.preventDefault();
      step(-1);
    } else if (e.key === 'ArrowDown') {
      e.preventDefault();
      step(1);
    } else if (e.key === 'PageUp') {
      e.preventDefault();
      step(-5);
    } else if (e.key === 'PageDown') {
      e.preventDefault();
      step(5);
    }
  };

  return (
    <div className="flex flex-col items-center gap-1">
      <span className="text-[11.5px] font-semibold text-[var(--text-tertiary)]">{unitLabel}</span>
      <div
        role="spinbutton"
        tabIndex={0}
        aria-label={ariaLabel}
        aria-valuemin={0}
        aria-valuemax={max - 1}
        aria-valuenow={value}
        aria-valuetext={`${String(value).padStart(2, '0')} ${unitLabel}`}
        onWheel={handleWheel}
        onKeyDown={handleKeyDown}
        className="flex w-[96px] flex-col items-center rounded-[16px] bg-[var(--fill-secondary)] py-1 select-none"
      >
        <button
          type="button"
          tabIndex={-1}
          aria-label={`-1 ${unitLabel}`}
          onClick={() => step(-1)}
          className="yuki-pressable tabular-nums flex h-[32px] w-full items-center justify-center border-0 bg-transparent text-[13.5px] font-medium text-[var(--text-tertiary)] opacity-65 hover:opacity-100"
        >
          {String(prevVal).padStart(2, '0')}
        </button>

        <div className="tabular-nums flex h-[42px] w-[80px] items-center justify-center rounded-[12px] bg-[var(--card-surface)] text-[20px] font-bold text-[var(--text-primary)] shadow-[0_1px_4px_rgba(0,0,0,0.08)]">
          {String(value).padStart(2, '0')}
        </div>

        <button
          type="button"
          tabIndex={-1}
          aria-label={`+1 ${unitLabel}`}
          onClick={() => step(1)}
          className="yuki-pressable tabular-nums flex h-[32px] w-full items-center justify-center border-0 bg-transparent text-[13.5px] font-medium text-[var(--text-tertiary)] opacity-65 hover:opacity-100"
        >
          {String(nextVal).padStart(2, '0')}
        </button>
      </div>
    </div>
  );
}

/**
 * 1:1 Web mirror of frontend/app/src/app/schedule/editor.tsx
 */
export function ScheduleEditorPage() {
  const { t, locale } = useAppTranslation();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const { assistants } = useChatAssistants();
  const intervalInputId = useId();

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
  const [dayOfMonth, setDayOfMonth] = useState(() =>
    parsedDateParam ? parsedDateParam.getDate() : new Date().getDate(),
  );
  const [onceDate, setOnceDate] = useState<Date>(() => defaultFutureDate(parsedDateParam));
  const [intervalText, setIntervalText] = useState('30');
  const [discardOpen, setDiscardOpen] = useState(false);
  const [formError, setFormError] = useState<TranslationKey | ApiError | null>(null);
  const [saving, setSaving] = useState(false);

  const intervalMinutes = intervalText ? Number(intervalText) : 0;

  const [minSelectableDate] = useState(() => {
    const now = new Date();
    return new Date(now.getFullYear(), now.getMonth(), now.getDate());
  });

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
    return formatWeeklySchedule(weekdays.toSorted((a, b) => a - b), hhmm, t, locale);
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
              <Loader2 className="size-4 animate-spin text-[var(--accent)]" aria-hidden="true" />
            ) : (
              <AppIcon name="check" size={20} color="var(--accent)" />
            )}
          </FloatingNavCircle>
        }
      />

      {loadingExisting ? (
        <div className="flex flex-1 items-center justify-center">
          <Loader2 className="size-6 animate-spin text-[var(--accent)]" aria-hidden="true" />
        </div>
      ) : (
        <div className="yuki-scroll yuki-scroll-with-topbar min-h-0 flex-1 overflow-y-auto px-4 pt-[calc(72px+env(safe-area-inset-top,0px))] pb-9">
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void handleSave();
            }}
            className="mx-auto flex w-full max-w-[560px] flex-col gap-3.5"
          >
            {/* Quick presets strip on create */}
            {!editing ? (
              <div className="yuki-snap-x flex gap-2 overflow-x-auto pb-0.5">
                {presets.map((p) => (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() => applyPreset(p)}
                    className="yuki-pressable flex h-[36px] shrink-0 items-center rounded-full border-0 bg-[var(--card-surface)] px-3.5 text-[12px] font-semibold text-[var(--text-primary)]"
                  >
                    {p.label}
                  </button>
                ))}
              </div>
            ) : null}

            {/* Assistant picker */}
            {showAssistantPicker ? (
              <div className="flex flex-col gap-2">
                <p className="ml-3 text-[12px] font-semibold text-[var(--text-secondary)]">
                  {t('chat.assistant')}
                </p>
                <div className="yuki-snap-x flex gap-2 overflow-x-auto pb-0.5">
                  {activeAssistants.map((a) => {
                    const active = effectiveAssistantId === a.id;
                    return (
                      <button
                        key={a.id}
                        type="button"
                        onClick={() => setSelectedAssistantId(a.id)}
                        className="yuki-pressable flex h-[38px] shrink-0 items-center gap-1.5 rounded-full border-0 pr-3.5 pl-1.5 text-[12px] font-semibold"
                        style={{
                          backgroundColor: active ? 'var(--accent-fill)' : 'var(--card-surface)',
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
                <p className="tabular-nums text-[15px] font-bold text-[var(--text-primary)]">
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
                  ariaLabel={t('schedule.time')}
                />
              ) : null}

              {frequency === 'interval' ? (
                <div className="flex flex-col gap-2">
                  <label
                    htmlFor={intervalInputId}
                    className="text-[12px] font-semibold text-[var(--text-secondary)]"
                  >
                    {t('schedule.interval')} ({t('schedule.minutes')})
                  </label>
                  <div className="flex flex-wrap items-center gap-2">
                    <input
                      id={intervalInputId}
                      type="number"
                      min={10}
                      max={43200}
                      value={intervalText}
                      onChange={(e) => setIntervalText(e.target.value)}
                      className="tabular-nums h-[44px] w-32 rounded-[12px] border-0 bg-[var(--fill-secondary)] px-3.5 text-[15.5px] font-bold text-[var(--text-primary)]"
                    />
                    <div className="flex flex-wrap gap-1.5">
                      {[15, 30, 60, 120, 360].map((m) => (
                        <button
                          key={m}
                          type="button"
                          onClick={() => setIntervalText(String(m))}
                          className="yuki-pressable h-[34px] rounded-full border-0 px-3 text-[11.5px] font-semibold"
                          style={{
                            backgroundColor:
                              intervalMinutes === m ? 'var(--accent-fill)' : 'var(--fill-secondary)',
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
                  {/* Apple-style digital wheel time picker (matches App WheelTimePicker, zero OS dropdown) */}
                  <div className="flex flex-col gap-3">
                    <div className="flex items-center justify-center gap-3 py-1">
                      <TimeWheelColumn
                        value={hour}
                        max={24}
                        unitLabel={t('calendar.hour')}
                        ariaLabel={t('schedule.time')}
                        onChange={setHour}
                      />
                      <span className="mt-5 text-[18px] font-bold text-[var(--text-tertiary)]">:</span>
                      <TimeWheelColumn
                        value={minute}
                        max={60}
                        unitLabel={t('calendar.minute')}
                        ariaLabel={t('schedule.minutes')}
                        onChange={setMinute}
                      />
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
                            className="yuki-pressable tabular-nums h-[32px] rounded-full border-0 px-3 text-[11.5px] font-semibold"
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
                            aria-pressed={active}
                            onClick={() => toggleWeekday(day)}
                            className="yuki-pressable flex h-[40px] items-center justify-center rounded-full border-0 text-[12px] font-semibold"
                            style={{
                              backgroundColor: active ? 'var(--accent-fill)' : 'var(--fill-secondary)',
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
              <p role="alert" className="text-center text-[12px] text-[var(--danger)]">
                {errorMessage}
              </p>
            ) : null}

            <button
              type="submit"
              disabled={saving}
              className="yuki-pressable mt-1 flex h-[50px] w-full items-center justify-center border-0 text-[14px] font-semibold text-white disabled:opacity-50"
              style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
            >
              {saving ? t('common.saving') : t('common.save')}
            </button>
          </form>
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
