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
import { Clock, Loader2, Pencil, Plus, Trash2 } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { EmptyState } from '@/components/common/empty-state.tsx';
import { SegmentedControl } from '@/components/common/segmented-control.tsx';
import { CalendarMonthPicker } from '@/components/schedules/calendar-picker.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Badge } from '@/components/ui/badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent } from '@/components/ui/card.tsx';
import { Switch } from '@/components/ui/switch.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { cn } from '@/lib/cn.ts';
import { useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

type ScheduleViewMode = 'calendar' | 'list';

export function SchedulesListPane() {
  const { t, locale } = useAppTranslation();
  const navigate = useNavigate();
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
  const [viewMode, setViewMode] = useState<ScheduleViewMode>('list');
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

  const renderScheduleList = () => {
    if (displayedItems.length === 0) {
      if (assistantScopedItems.length === 0) {
        return (
          <div className="space-y-4">
            <EmptyState
              icon={<Clock className="size-5 text-(--status-warning-fg)" />}
              title={t('schedule.empty')}
              action={
                <Button type="button" onClick={() => openCreate()}>
                  <Plus className="size-4" />
                  {t('schedule.new')}
                </Button>
              }
            />
            <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
              {getSchedulePresets(t).map((preset) => (
                <button
                  key={preset.id}
                  type="button"
                  onClick={() => openCreate(preset)}
                  className="flex items-start justify-between gap-3 rounded-2xl bg-(--bg-cell) p-4 text-left transition-colors hover:bg-(--fill-1)"
                >
                  <div className="min-w-0 flex-1">
                    <p className="text-[13.5px] font-semibold text-foreground">{preset.label}</p>
                    <p className="mt-1 line-clamp-2 text-[12px] text-muted-foreground">
                      {preset.prompt}
                    </p>
                  </div>
                  <Plus className="mt-0.5 size-4 shrink-0 text-(--accent)" />
                </button>
              ))}
            </div>
          </div>
        );
      }

      return (
        <Card>
          <CardContent className="py-12 text-center text-[13px] text-muted-foreground">
            {t('schedule.emptyDate')}
          </CardContent>
        </Card>
      );
    }

    return (
      <Card>
        <CardContent className="divide-y divide-(--border-subtle) p-0">
          {displayedItems.map((sched) => {
            const owner = assistantMap.get(sched.assistantId);
            return (
              <div
                key={sched.id}
                className="flex items-start justify-between gap-4 px-5 py-4 transition-colors hover:bg-(--fill-1)"
              >
                <div className="min-w-0 flex-1 space-y-1">
                  <button
                    type="button"
                    onClick={() => openEdit(sched)}
                    className="block w-full border-0 bg-transparent p-0 text-left"
                  >
                    <p
                      className={cn(
                        'tabular-nums text-[15px] font-semibold',
                        sched.enabled ? 'text-foreground' : 'text-(--label-3)',
                      )}
                    >
                      {formatScheduleHuman(sched, t, locale)}
                    </p>
                    <p className="mt-0.5 truncate text-[13.5px] font-medium text-foreground">
                      {sched.name}
                    </p>
                    <p className="mt-1 line-clamp-2 text-[12.5px] text-muted-foreground">
                      {sched.promptPayload}
                    </p>
                  </button>

                  {owner ? (
                    <div className="pt-1.5">
                      <button
                        type="button"
                        onClick={() => navigate(`/chat/${owner.id}`)}
                        className="inline-flex items-center gap-1.5 rounded-full border-0 bg-(--fill-2) py-0.5 pr-2.5 pl-1 text-[11.5px] font-medium text-muted-foreground transition-colors hover:text-foreground"
                      >
                        <AvatarBadge
                          name={owner.name}
                          seed={owner.id}
                          assetId={owner.avatarAssetId}
                          size={18}
                        />
                        <span className="max-w-[140px] truncate">{owner.name}</span>
                      </button>
                    </div>
                  ) : null}
                </div>

                <div className="flex shrink-0 items-center gap-2">
                  <Switch
                    checked={sched.enabled}
                    onCheckedChange={(val) => void handleToggleEnabled(sched, val)}
                    aria-label={sched.name}
                  />
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-xs"
                    onClick={() => openEdit(sched)}
                    aria-label={t('schedule.edit')}
                  >
                    <Pencil className="size-3.5" />
                  </Button>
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
        </CardContent>
      </Card>
    );
  };

  return (
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar
        title={t('tabs.schedules')}
        subtitle={enabledCount > 0 ? `${t('schedule.active')} ${enabledCount}` : undefined}
        actions={
          <div className="flex items-center gap-2">
            {activeAssistants.length > 0 ? (
              <>
                <SegmentedControl
                  value={viewMode}
                  onValueChange={setViewMode}
                  options={viewModeOptions}
                  ariaLabel={t('tabs.schedules')}
                />
                <Button type="button" size="sm" onClick={() => openCreate()}>
                  <Plus className="size-3.5" />
                  <span className="hidden sm:inline">{t('schedule.new')}</span>
                </Button>
              </>
            ) : null}
          </div>
        }
      />

      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto flex w-full max-w-5xl flex-col gap-5">
          {/* Assistant filter strip */}
          {activeAssistants.length > 1 ? (
            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                onClick={() => setFilterAssistantId('all')}
                className={cn(
                  'inline-flex h-8 items-center rounded-full border-0 px-3.5 text-[12.5px] font-medium transition-colors',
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
                      'inline-flex h-8 items-center gap-1.5 rounded-full border-0 pr-3 pl-1.5 text-[12.5px] font-medium transition-colors',
                      active
                        ? 'bg-(--accent) text-white'
                        : 'bg-(--bg-cell) text-foreground hover:bg-(--fill-2)',
                    )}
                  >
                    <AvatarBadge name={a.name} seed={a.id} assetId={a.avatarAssetId} size={20} />
                    <span className="max-w-[120px] truncate">{a.name}</span>
                    {count > 0 ? (
                      <Badge
                        variant={active ? 'secondary' : 'outline'}
                        className={cn(
                          'h-4.5 px-1.5 text-[10.5px] tabular-nums',
                          active ? 'bg-white/20 text-white' : '',
                        )}
                      >
                        {count}
                      </Badge>
                    ) : null}
                  </button>
                );
              })}
            </div>
          ) : null}

          {loading ? (
            <div className="flex justify-center py-20">
              <Loader2 className="size-6 animate-spin text-(--accent)" />
            </div>
          ) : activeAssistants.length === 0 ? (
            <EmptyState
              icon={<Clock className="size-5 text-(--status-warning-fg)" />}
              title={t('assistant.createRequired')}
              action={
                <Button type="button" onClick={() => navigate('/assistant/new')}>
                  {t('assistant.create')}
                </Button>
              }
            />
          ) : viewMode === 'calendar' ? (
            <div className="grid grid-cols-1 items-start gap-5 lg:grid-cols-[340px_1fr]">
              <Card>
                <CardContent>
                  <CalendarMonthPicker
                    selectedDate={selectedDate}
                    markedDateKeys={markedDateKeys}
                    onSelectDate={setSelectedDate}
                    onMonthChange={(y, m) => {
                      setCalendarYear(y);
                      setCalendarMonth(m);
                    }}
                  />
                </CardContent>
              </Card>

              <div className="space-y-3">
                <div className="flex items-center justify-between">
                  <h2 className="text-[14px] font-semibold text-foreground">
                    {formatDayWithWeekday(selectedDate, locale)}
                  </h2>
                  <Button type="button" size="xs" variant="secondary" onClick={() => openCreate()}>
                    <Plus className="size-3.5" />
                    {t('schedule.newShort')}
                  </Button>
                </div>
                {renderScheduleList()}
              </div>
            </div>
          ) : (
            renderScheduleList()
          )}
        </div>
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
