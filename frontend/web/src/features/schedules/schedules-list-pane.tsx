import {
  ApiError,
  doesScheduleFireOnDate,
  formatDayWithWeekday,
  formatScheduleHuman,
  getSchedulePresets,
  toDateKey,
  type Assistant,
  type AssistantSchedule,
  type SchedulePreset,
} from '@yuki/core';
import { ChevronRight, Clock, Loader2, Plus, Trash2 } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { SegmentedControl } from '@/components/common/segmented-control.tsx';
import { CalendarMonthPicker } from '@/components/schedules/calendar-picker.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Switch } from '@/components/ui/switch.tsx';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip.tsx';
import { useIsRegularWidth } from '@/layouts/shell-utils.ts';
import { cn } from '@/lib/cn.ts';
import { useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

type ScheduleViewMode = 'calendar' | 'list';

export function SchedulesListPane() {
  const { t, locale } = useAppTranslation();
  const navigate = useNavigate();
  const isRegular = useIsRegularWidth();
  const { assistants } = useChatAssistants();

  const viewModeOptions: Array<{ value: ScheduleViewMode; label: string }> = [
    { value: 'calendar', label: t('schedule.calendar') },
    { value: 'list', label: t('schedule.list') },
  ];

  const activeAssistants = useMemo(
    () => assistants.filter((a) => !a.archived),
    [assistants],
  );
  const assistantMap = useMemo(() => {
    const map = new Map<string, Assistant>();
    for (const a of activeAssistants) map.set(a.id, a);
    return map;
  }, [activeAssistants]);

  const [items, setItems] = useState<AssistantSchedule[]>([]);
  const [loading, setLoading] = useState(true);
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

  useEffect(() => {
    let active = true;
    yukiApi
      .listAllSchedules()
      .then((res) => {
        if (active) setItems(res.items ?? []);
      })
      .catch(() => undefined)
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const assistantScopedItems = useMemo(() => {
    const base =
      filterAssistantId === 'all'
        ? items
        : items.filter((s) => s.assistantId === filterAssistantId);
    return base.toSorted((a, b) => {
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

  const enabledCount = useMemo(() => items.filter((s) => s.enabled).length, [items]);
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

    const qs = new URLSearchParams();
    if (defaultCreateAssistantId) qs.set('assistantId', defaultCreateAssistantId);
    if (preset) qs.set('presetId', preset.id);
    if (useDateParam) qs.set('date', toDateKey(selectedDate));
    navigate(`/schedule/editor?${qs.toString()}`);
  };

  const openEdit = (sched: AssistantSchedule) => {
    const qs = new URLSearchParams({
      scheduleId: sched.id,
      assistantId: sched.assistantId,
    });
    navigate(`/schedule/editor?${qs.toString()}`);
  };

  const handleToggleEnabled = async (sched: AssistantSchedule, next: boolean) => {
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
      toast.error(err instanceof ApiError ? err.message : t('common.deleteFailed'));
    } finally {
      setDeleting(false);
    }
  };

  return (
    <div className="flex h-full flex-col overflow-hidden bg-(--bg-sidebar) select-none">
      {/* Header */}
      <header className="yuki-window-drag flex h-13 shrink-0 items-center justify-between gap-2 border-b border-(--separator)/60 px-3.5">
        <div className="flex min-w-0 items-center gap-2">
          <h1 className="m-0 truncate text-[15px] font-semibold tracking-[-0.015em] text-foreground">
            {t('tabs.schedules')}
          </h1>
          {enabledCount > 0 ? (
            <span className="tabular-nums shrink-0 rounded-full bg-(--accent-soft) px-2 py-0.5 text-[10.5px] font-semibold text-(--accent)">
              {t('schedule.active')} {enabledCount}
            </span>
          ) : null}
        </div>

        {activeAssistants.length > 0 ? (
          <Tooltip>
            <TooltipTrigger
              render={
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  aria-label={t('schedule.new')}
                  onClick={() => openCreate()}
                  className="text-muted-foreground hover:text-foreground"
                />
              }
            >
              <Plus className="size-4" strokeWidth={1.75} aria-hidden="true" />
            </TooltipTrigger>
            <TooltipContent>{t('schedule.new')}</TooltipContent>
          </Tooltip>
        ) : null}
      </header>

      <div className="yuki-scroll flex min-h-0 flex-1 flex-col gap-3 overflow-y-auto px-3 pt-2.5 pb-5">
        {activeAssistants.length > 0 ? (
          <SegmentedControl
            value={viewMode}
            onValueChange={setViewMode}
            options={viewModeOptions}
            ariaLabel={t('tabs.schedules')}
            className="w-full [&>button]:flex-1"
          />
        ) : null}

        {/* Assistant filter strip */}
        {activeAssistants.length > 1 ? (
          <div className="flex gap-1.5 overflow-x-auto pb-0.5">
            <button
              type="button"
              onClick={() => setFilterAssistantId('all')}
              className={cn(
                'flex h-7.5 shrink-0 items-center rounded-full border-0 px-3 text-[11.5px] font-medium transition-colors',
                filterAssistantId === 'all'
                  ? 'bg-(--accent) text-white'
                  : 'bg-(--bg-cell) text-foreground hover:bg-(--fill-2)',
              )}
            >
              {t('schedule.all', { count: items.length })}
            </button>

            {activeAssistants.map((a) => {
              const active = filterAssistantId === a.id;
              const count = items.filter((s) => s.assistantId === a.id).length;
              return (
                <button
                  key={a.id}
                  type="button"
                  onClick={() => setFilterAssistantId(a.id)}
                  className={cn(
                    'flex h-7.5 shrink-0 items-center gap-1.5 rounded-full border-0 pr-2.5 pl-1 text-[11.5px] font-medium transition-colors',
                    active
                      ? 'bg-(--accent) text-white'
                      : 'bg-(--bg-cell) text-foreground hover:bg-(--fill-2)',
                  )}
                >
                  <AvatarBadge name={a.name} seed={a.id} assetId={a.avatarAssetId} size={20} />
                  <span className="max-w-[96px] truncate">
                    {a.name}
                    {count > 0 ? ` · ${count}` : ''}
                  </span>
                </button>
              );
            })}
          </div>
        ) : null}

        {loading ? (
          <div className="flex justify-center py-12">
            <Loader2 className="size-5 animate-spin text-(--accent)" />
          </div>
        ) : activeAssistants.length === 0 ? (
          isRegular ? (
            <div className="py-12 text-center text-[12.5px] text-muted-foreground">
              {t('schedule.empty')}
            </div>
          ) : (
            <div className="flex flex-col items-center gap-3 py-12 text-center">
              <span className="flex size-12 items-center justify-center rounded-full bg-(--status-warning-bg) text-(--status-warning-fg)">
                <Clock className="size-5" />
              </span>
              <p className="text-[13.5px] font-medium text-foreground">
                {t('assistant.createRequired')}
              </p>
              <Button type="button" size="sm" onClick={() => navigate('/assistant/new')}>
                {t('assistant.create')}
              </Button>
            </div>
          )
        ) : (
          <>
            {viewMode === 'calendar' ? (
              <div className="rounded-xl bg-(--bg-cell) p-3 shadow-(--shadow-control)">
                <CalendarMonthPicker
                  selectedDate={selectedDate}
                  markedDateKeys={markedDateKeys}
                  onSelectDate={setSelectedDate}
                  onMonthChange={(y, m) => {
                    setCalendarYear(y);
                    setCalendarMonth(m);
                  }}
                />
              </div>
            ) : null}

            {viewMode === 'calendar' ? (
              <div className="flex items-center justify-between px-1">
                <span className="text-[12px] font-medium text-muted-foreground">
                  {formatDayWithWeekday(selectedDate, locale)}
                </span>
                <button
                  type="button"
                  onClick={() => openCreate()}
                  className="border-0 bg-transparent text-[12px] font-medium text-(--accent) hover:underline"
                >
                  {t('schedule.newShort')}
                </button>
              </div>
            ) : null}

            {displayedItems.length === 0 ? (
              assistantScopedItems.length === 0 ? (
                <div className="space-y-2.5 pt-2">
                  <p className="text-center text-[13px] font-medium text-muted-foreground">
                    {t('schedule.empty')}
                  </p>
                  <div className="space-y-2">
                    {getSchedulePresets(t).map((preset) => (
                      <button
                        key={preset.id}
                        type="button"
                        onClick={() => openCreate(preset)}
                        className="flex w-full items-center justify-between gap-2 rounded-xl border-0 bg-(--bg-cell) px-3.5 py-2.5 text-left transition-colors hover:bg-(--fill-2)"
                      >
                        <div className="min-w-0 flex-1">
                          <p className="truncate text-[13px] font-medium text-foreground">
                            {preset.label}
                          </p>
                          <p className="mt-0.5 truncate text-[11.5px] text-muted-foreground">
                            {preset.prompt}
                          </p>
                        </div>
                        <Plus className="size-4 shrink-0 text-(--accent)" />
                      </button>
                    ))}
                  </div>
                </div>
              ) : (
                <p className="py-6 text-center text-[12.5px] text-muted-foreground">
                  {t('schedule.emptyDate')}
                </p>
              )
            ) : (
              <div className="space-y-2">
                {displayedItems.map((sched) => {
                  const owner = assistantMap.get(sched.assistantId);
                  return (
                    <div
                      key={sched.id}
                      className="rounded-xl bg-(--bg-cell) p-3 shadow-(--shadow-control)"
                    >
                      <div className="flex items-start justify-between gap-2">
                        <button
                          type="button"
                          onClick={() => openEdit(sched)}
                          className="min-w-0 flex-1 border-0 bg-transparent p-0 text-left"
                        >
                          <p
                            className={cn(
                              'tabular-nums text-[14.5px] font-semibold',
                              sched.enabled ? 'text-foreground' : 'text-(--label-3)',
                            )}
                          >
                            {formatScheduleHuman(sched, t, locale)}
                          </p>
                          <p className="mt-0.5 truncate text-[13px] font-medium text-foreground">
                            {sched.name}
                          </p>
                        </button>
                        <Switch
                          checked={sched.enabled}
                          onCheckedChange={(val) => void handleToggleEnabled(sched, val)}
                          aria-label={sched.name}
                        />
                      </div>

                      <p className="mt-1.5 line-clamp-2 text-[12px] leading-relaxed text-muted-foreground">
                        {sched.promptPayload}
                      </p>

                      <div className="mt-2.5 flex items-center justify-between gap-2">
                        {owner ? (
                          <button
                            type="button"
                            onClick={() => navigate(`/chat/${owner.id}`)}
                            className="inline-flex items-center gap-1.5 rounded-full border-0 bg-(--fill-2) py-0.5 pr-2 pl-1 text-[11px] font-medium text-muted-foreground hover:text-foreground"
                          >
                            <AvatarBadge
                              name={owner.name}
                              seed={owner.id}
                              assetId={owner.avatarAssetId}
                              size={16}
                            />
                            <span className="max-w-[110px] truncate">{owner.name}</span>
                            <ChevronRight className="size-3 text-(--label-3)" />
                          </button>
                        ) : (
                          <span />
                        )}

                        <Button
                          type="button"
                          variant="ghost"
                          size="icon-xs"
                          onClick={() => setDeleteTarget(sched)}
                          aria-label={t('common.delete')}
                          className="text-(--label-3) hover:bg-(--status-danger-bg) hover:text-(--status-danger-fg)"
                        >
                          <Trash2 className="size-3.5" />
                        </Button>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </>
        )}
      </div>

      <ConfirmDialog
        open={deleteTarget !== null}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null);
        }}
        title={
          deleteTarget
            ? t('common.deleteNamed', { name: deleteTarget.name })
            : t('schedule.delete')
        }
        description={t('schedule.deleteMessage')}
        confirmLabel={t('common.delete')}
        cancelLabel={t('common.cancel')}
        loading={deleting}
        onConfirm={handleDelete}
      />
    </div>
  );
}
