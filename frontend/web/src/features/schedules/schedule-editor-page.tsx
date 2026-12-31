import {
  ApiError,
  buildCronExpression,
  formatDayWithWeekday,
  formatIntervalLabel,
  formatWeekday,
  formatWeeklySchedule,
  getSchedulePresets,
  parseCronToPicker,
  parseDateKey,
  WEEKDAYS_MONDAY_FIRST,
  type AssistantSchedule,
  type ScheduleFrequency,
  type SchedulePreset,
  type TranslationKey,
} from '@yuki/core';
import { Clock, Loader2 } from 'lucide-react';
import { useEffect, useId, useMemo, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { FormField } from '@/components/common/form-field.tsx';
import { SegmentedControl } from '@/components/common/segmented-control.tsx';
import {
  CalendarMonthPicker,
  MonthDayGridPicker,
} from '@/components/schedules/calendar-picker.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent } from '@/components/ui/card.tsx';
import { Input } from '@/components/ui/input.tsx';
import { Textarea } from '@/components/ui/textarea.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { cn } from '@/lib/cn.ts';
import { useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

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
    return formatWeeklySchedule(
      weekdays.toSorted((a, b) => a - b),
      hhmm,
      t,
      locale,
    );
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

  const frequencyOptions: Array<{ value: ScheduleFrequency; label: string }> = [
    { value: 'daily', label: t('schedule.frequency.daily') },
    { value: 'weekly', label: t('schedule.frequency.weekly') },
    { value: 'monthly', label: t('schedule.frequency.monthly') },
    { value: 'interval', label: t('schedule.frequency.interval') },
    { value: 'once', label: t('schedule.frequency.once') },
  ];

  const errorMessage =
    formError instanceof ApiError ? formError.message : formError ? t(formError) : null;

  const timeValue = `${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}`;

  return (
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar
        title={scheduleId ? t('schedule.edit') : t('schedule.new')}
        onBack={handleClose}
        actions={
          <Button
            type="button"
            size="sm"
            disabled={saving || loadingExisting}
            onClick={() => void handleSave()}
          >
            {saving ? t('common.saving') : t('common.save')}
          </Button>
        }
      />

      {loadingExisting ? (
        <div className="flex flex-1 items-center justify-center">
          <Loader2 className="size-6 animate-spin text-(--accent)" aria-hidden="true" />
        </div>
      ) : (
        <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void handleSave();
            }}
            className="mx-auto flex w-full max-w-2xl flex-col gap-5"
          >
            {/* Quick presets strip on create */}
            {!editing ? (
              <div className="flex flex-wrap gap-2">
                {presets.map((p) => (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() => applyPreset(p)}
                    className="inline-flex h-8 items-center rounded-full border-0 bg-(--bg-cell) px-3.5 text-[12px] font-medium text-foreground transition-colors hover:bg-(--fill-2)"
                  >
                    {p.label}
                  </button>
                ))}
              </div>
            ) : null}

            {/* Assistant picker */}
            {showAssistantPicker ? (
              <div className="space-y-2">
                <p className="text-[12.5px] font-medium text-muted-foreground">
                  {t('chat.assistant')}
                </p>
                <div className="flex flex-wrap gap-2">
                  {activeAssistants.map((a) => {
                    const active = effectiveAssistantId === a.id;
                    return (
                      <button
                        key={a.id}
                        type="button"
                        onClick={() => setSelectedAssistantId(a.id)}
                        className={cn(
                          'inline-flex h-9 items-center gap-2 rounded-full border-0 pr-3.5 pl-1.5 text-[12.5px] font-medium transition-colors',
                          active
                            ? 'bg-(--accent) text-white'
                            : 'bg-(--bg-cell) text-foreground hover:bg-(--fill-2)',
                        )}
                      >
                        <AvatarBadge name={a.name} seed={a.id} assetId={a.avatarAssetId} size={22} />
                        <span>{a.name}</span>
                      </button>
                    );
                  })}
                </div>
              </div>
            ) : null}

            {/* Live summary Card */}
            <Card>
              <CardContent className="flex items-center gap-3 py-4">
                <span className="flex size-9 shrink-0 items-center justify-center rounded-xl bg-(--accent-soft) text-(--accent)">
                  <Clock className="size-4.5" />
                </span>
                <p className="tabular-nums text-[15px] font-semibold text-foreground">
                  {scheduleSummary}
                </p>
              </CardContent>
            </Card>

            {/* Frequency + Time/Date card */}
            <Card>
              <CardContent className="space-y-5">
                {allowFrequencySwitch ? (
                  <SegmentedControl
                    value={frequency}
                    onValueChange={setFrequency}
                    options={frequencyOptions}
                    ariaLabel={t('schedule.time')}
                    className="w-full [&>button]:flex-1"
                  />
                ) : null}

                {frequency === 'interval' ? (
                  <div className="space-y-2.5">
                    <label
                      htmlFor={intervalInputId}
                      className="text-[13px] font-medium text-foreground"
                    >
                      {t('schedule.interval')} ({t('schedule.minutes')})
                    </label>
                    <div className="flex flex-wrap items-center gap-2.5">
                      <Input
                        id={intervalInputId}
                        type="number"
                        min={10}
                        max={43200}
                        value={intervalText}
                        onChange={(e) => setIntervalText(e.target.value)}
                        className="w-32 tabular-nums font-semibold"
                      />
                      <div className="flex flex-wrap gap-1.5">
                        {[15, 30, 60, 120, 360].map((m) => (
                          <button
                            key={m}
                            type="button"
                            onClick={() => setIntervalText(String(m))}
                            className={cn(
                              'h-8 rounded-full border-0 px-3 text-[12px] font-medium transition-colors',
                              intervalMinutes === m
                                ? 'bg-(--accent) text-white'
                                : 'bg-(--fill-2) text-muted-foreground hover:text-foreground',
                            )}
                          >
                            {formatIntervalLabel(m, t)}
                          </button>
                        ))}
                      </div>
                    </div>
                  </div>
                ) : (
                  <>
                    <div className="flex flex-wrap items-center gap-3">
                      <FormField htmlFor="schedule-time" label={t('schedule.time')} className="w-40">
                        <Input
                          id="schedule-time"
                          type="time"
                          value={timeValue}
                          onChange={(e) => {
                            const [hStr, mStr] = e.target.value.split(':');
                            const h = Number(hStr);
                            const m = Number(mStr);
                            if (Number.isFinite(h) && Number.isFinite(m)) {
                              setHour(h);
                              setMinute(m);
                            }
                          }}
                          className="tabular-nums font-semibold"
                        />
                      </FormField>

                      <div className="flex flex-wrap items-center gap-1.5 pt-5">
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
                              className={cn(
                                'tabular-nums h-8 rounded-full border-0 px-3 text-[12px] font-medium transition-colors',
                                active
                                  ? 'bg-(--accent-soft) text-(--accent)'
                                  : 'bg-(--fill-2) text-muted-foreground hover:text-foreground',
                              )}
                            >
                              {qt.label}
                            </button>
                          );
                        })}
                      </div>
                    </div>

                    {frequency === 'weekly' ? (
                      <div className="grid grid-cols-7 gap-2">
                        {WEEKDAYS_MONDAY_FIRST.map((day) => {
                          const active = weekdays.includes(day);
                          return (
                            <button
                              key={day}
                              type="button"
                              aria-pressed={active}
                              onClick={() => toggleWeekday(day)}
                              className={cn(
                                'flex h-9 items-center justify-center rounded-xl border-0 text-[12.5px] font-medium transition-colors',
                                active
                                  ? 'bg-(--accent) text-white'
                                  : 'bg-(--fill-2) text-foreground hover:bg-(--fill-3)',
                              )}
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
              </CardContent>
            </Card>

            {/* Title & prompt Card */}
            <Card>
              <CardContent className="space-y-4">
                <FormField htmlFor="schedule-name" label={t('schedule.name')} required>
                  <Input
                    id="schedule-name"
                    placeholder={t('schedule.nameHint')}
                    value={title}
                    onChange={(e) => setTitle(e.target.value)}
                  />
                </FormField>

                <FormField htmlFor="schedule-prompt" label={t('schedule.prompt')} required>
                  <Textarea
                    id="schedule-prompt"
                    placeholder={t('schedule.promptHint')}
                    rows={4}
                    value={prompt}
                    onChange={(e) => setPrompt(e.target.value)}
                  />
                </FormField>
              </CardContent>
            </Card>

            {errorMessage ? (
              <p role="alert" className="text-center text-[12.5px] font-medium text-(--status-danger-fg)">
                {errorMessage}
              </p>
            ) : null}

            <div className="flex items-center justify-end gap-2.5">
              <Button type="button" variant="outline" onClick={handleClose}>
                {t('common.cancel')}
              </Button>
              <Button type="submit" disabled={saving}>
                {saving ? t('common.saving') : t('common.save')}
              </Button>
            </div>
          </form>
        </div>
      )}

      <ConfirmDialog
        open={discardOpen}
        onOpenChange={setDiscardOpen}
        title={t('common.discardChangesTitle')}
        description={t('common.discardChangesMessage')}
        confirmLabel={t('common.discard')}
        cancelLabel={t('common.keepEditing')}
        onConfirm={() => {
          setDiscardOpen(false);
          navigate(-1);
        }}
      />
    </div>
  );
}
