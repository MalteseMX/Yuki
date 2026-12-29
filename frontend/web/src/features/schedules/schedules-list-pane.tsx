import {
  ApiError,
  concentric,
  doesScheduleFireOnDate,
  formatDayWithWeekday,
  formatScheduleHuman,
  getSchedulePresets,
  Radii,
  toDateKey,
  type Assistant,
  type AssistantSchedule,
  type SchedulePreset,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { DOCK_RESERVED_HEIGHT } from '@/components/glass/dock-constants.ts';
import { GlassConfirmModal } from '@/components/glass/glass-modal.tsx';
import { BentoCard } from '@/components/glass/liquid-glass-surface.tsx';
import { CalendarMonthPicker } from '@/components/schedules/calendar-picker.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { AppleSwitch, SegmentedPills } from '@/components/ui/glass-input.tsx';
import { useIsRegularWidth } from '@/layouts/shell-utils.ts';
import { useChat } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

type ScheduleViewMode = 'calendar' | 'list';

/**
 * 1:1 Web mirror of frontend/app/src/app/(tabs)/schedules.tsx
 */
export function SchedulesListPane() {
  const { t, locale } = useAppTranslation();
  const navigate = useNavigate();
  const isRegular = useIsRegularWidth();
  const { assistants } = useChat();

  const viewModeOptions: readonly { value: ScheduleViewMode; label: string }[] = [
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
    <div
      className={
        isRegular
          ? 'flex min-h-full flex-col gap-3 px-3 pt-3'
          : 'flex min-h-full flex-col gap-3 px-4 pt-3'
      }
      style={{ paddingBottom: isRegular ? 24 : DOCK_RESERVED_HEIGHT + 24 }}
    >
      {/* Header: compact mobile shows 30px large title; regular desktop integrates view mode + add cleanly */}
      {isRegular ? (
        activeAssistants.length > 0 ? (
          <div className="flex items-center gap-2">
            <div className="min-w-0 flex-1">
              <SegmentedPills
                options={viewModeOptions}
                value={viewMode}
                onChange={setViewMode}
                outerRadius={10}
              />
            </div>
            <button
              type="button"
              onClick={() => openCreate()}
              aria-label={t('schedule.new')}
              className="yuki-pressable flex size-[36px] shrink-0 items-center justify-center rounded-[10px] border-0 bg-[var(--card-surface)] transition-colors hover:bg-[var(--fill-subtle)]"
            >
              <AppIcon name="plus" size={18} color="var(--accent)" />
            </button>
          </div>
        ) : null
      ) : (
        <>
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2.5">
              <h1 className="text-[30px] font-bold tracking-[-0.5px] text-[var(--text-primary)]">
                {t('tabs.schedules')}
              </h1>
              {enabledCount > 0 ? (
                <span
                  className="tabular-nums rounded-full px-2.5 py-1 text-[12px] font-semibold"
                  style={{
                    backgroundColor: 'var(--accent-soft)',
                    color: 'var(--accent)',
                  }}
                >
                  {t('schedule.active')} {enabledCount}
                </span>
              ) : null}
            </div>

            {activeAssistants.length > 0 ? (
              <button
                type="button"
                onClick={() => openCreate()}
                aria-label={t('schedule.new')}
                className="yuki-pressable yuki-touch-target flex size-[40px] items-center justify-center rounded-full border-0 bg-[var(--card-surface)]"
              >
                <AppIcon name="plus" size={20} color="var(--accent)" />
              </button>
            ) : null}
          </div>

          {activeAssistants.length > 0 ? (
            <SegmentedPills
              options={viewModeOptions}
              value={viewMode}
              onChange={setViewMode}
              outerRadius={Radii.control}
            />
          ) : null}
        </>
      )}

      {/* Assistant filter strip */}
      {activeAssistants.length > 1 ? (
        <div className="yuki-snap-x flex gap-2 overflow-x-auto py-0.5">
          <button
            type="button"
            onClick={() => setFilterAssistantId('all')}
            className="yuki-pressable flex h-[34px] shrink-0 items-center justify-center rounded-full border-0 px-3.5 text-[13px] font-semibold"
            style={{
              backgroundColor:
                filterAssistantId === 'all' ? 'var(--accent-fill)' : 'var(--card-surface)',
              color: filterAssistantId === 'all' ? '#FFFFFF' : 'var(--text-primary)',
            }}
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
                className="yuki-pressable flex h-[34px] shrink-0 items-center gap-1.5 rounded-full border-0 pr-3 pl-1.5 text-[13px] font-semibold"
                style={{
                  backgroundColor: active ? 'var(--accent-fill)' : 'var(--card-surface)',
                  color: active ? '#FFFFFF' : 'var(--text-primary)',
                }}
              >
                <AvatarBadge name={a.name} seed={a.id} assetId={a.avatarAssetId} size={22} />
                <span className="max-w-[110px] truncate">
                  {a.name}
                  {count > 0 ? ` · ${count}` : ''}
                </span>
              </button>
            );
          })}
        </div>
      ) : null}

      {loading ? (
        <div className="flex justify-center py-16">
          <Loader2 className="size-6 animate-spin text-[var(--accent)]" />
        </div>
      ) : activeAssistants.length === 0 ? (
        isRegular ? (
          <div className="flex flex-col items-center gap-2 pt-16 text-center">
            <p className="text-[14px] font-medium text-[var(--text-secondary)]">
              {t('schedule.empty')}
            </p>
          </div>
        ) : (
          <div className="flex flex-col items-center gap-3.5 pt-[52px]">
            <div
              className="flex size-[60px] items-center justify-center rounded-full"
              style={{ backgroundColor: 'var(--warning-soft)' }}
            >
              <AppIcon name="clock" size={28} color="var(--warning)" />
            </div>
            <p className="text-[16px] font-semibold text-[var(--text-primary)]">
              {t('assistant.createRequired')}
            </p>
            <button
              type="button"
              onClick={() => navigate('/assistant/new')}
              className="yuki-pressable mt-1 flex h-[44px] items-center justify-center border-0 px-5 text-[14.5px] font-semibold text-white"
              style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
            >
              {t('assistant.create')}
            </button>
          </div>
        )
      ) : (
        <>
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
            <div className="mt-0.5 flex items-center justify-between px-1.5">
              <span className="text-[13.5px] font-semibold text-[var(--text-secondary)]">
                {formatDayWithWeekday(selectedDate, locale)}
              </span>
              <button
                type="button"
                onClick={() => openCreate()}
                className="yuki-pressable border-0 bg-transparent text-[13.5px] font-semibold text-[var(--accent)]"
              >
                {t('schedule.newShort')}
              </button>
            </div>
          ) : null}

          {displayedItems.length === 0 ? (
            assistantScopedItems.length === 0 ? (
              <div className="flex flex-col items-center gap-3 pt-3">
                <p className="text-[16px] font-semibold text-[var(--text-primary)]">
                  {t('schedule.empty')}
                </p>
                <div className="flex w-full flex-col gap-2.5">
                  {getSchedulePresets(t).map((preset) => (
                    <button
                      key={preset.id}
                      type="button"
                      onClick={() => openCreate(preset)}
                      className="yuki-pressable flex w-full items-center justify-between gap-3 border-0 bg-[var(--card-surface)] px-4 py-3.5 text-left"
                      style={{ borderRadius: Radii.card }}
                    >
                      <div className="min-w-0 flex-1">
                        <p className="text-[15px] font-semibold text-[var(--text-primary)]">
                          {preset.label}
                        </p>
                        <p className="mt-0.5 truncate text-[13px] text-[var(--text-secondary)]">
                          {preset.prompt}
                        </p>
                      </div>
                      <AppIcon name="plus" size={18} color="var(--accent)" />
                    </button>
                  ))}
                </div>
              </div>
            ) : (
              <p className="py-7 text-center text-[14px] text-[var(--text-secondary)]">
                {t('schedule.emptyDate')}
              </p>
            )
          ) : (
            displayedItems.map((sched) => {
              const owner = assistantMap.get(sched.assistantId);
              return (
                <BentoCard key={sched.id} padding={14} radius={Radii.card}>
                  <div className="flex items-start justify-between gap-3">
                    <button
                      type="button"
                      onClick={() => openEdit(sched)}
                      className="min-w-0 flex-1 border-0 bg-transparent p-0 text-left"
                    >
                      <p
                        className="tabular-nums text-[21px] font-bold"
                        style={{
                          color: sched.enabled ? 'var(--text-primary)' : 'var(--text-tertiary)',
                        }}
                      >
                        {formatScheduleHuman(sched, t, locale)}
                      </p>
                      <p className="mt-0.5 truncate text-[15px] font-semibold text-[var(--text-primary)]">
                        {sched.name}
                      </p>
                    </button>

                    <AppleSwitch
                      checked={sched.enabled}
                      onChange={(val) => void handleToggleEnabled(sched, val)}
                      ariaLabel={sched.name}
                    />
                  </div>

                  <p className="mt-2 line-clamp-2 text-[13.5px] leading-[19px] text-[var(--text-secondary)]">
                    {sched.promptPayload}
                  </p>

                  <div className="mt-2.5 flex items-center justify-between gap-2">
                    {owner ? (
                      <button
                        type="button"
                        onClick={() => navigate(`/chat/${owner.id}`)}
                        className="yuki-pressable flex items-center gap-1.5 border-0 py-1 pr-2 pl-1"
                        style={{
                          backgroundColor: 'var(--fill-secondary)',
                          borderRadius: concentric(Radii.card, 14),
                        }}
                      >
                        <AvatarBadge
                          name={owner.name}
                          seed={owner.id}
                          assetId={owner.avatarAssetId}
                          size={18}
                        />
                        <span className="max-w-[130px] truncate text-[12px] font-semibold text-[var(--text-secondary)]">
                          {owner.name}
                        </span>
                        <AppIcon name="chevron-right" size={12} color="var(--text-tertiary)" />
                      </button>
                    ) : (
                      <span />
                    )}

                    <button
                      type="button"
                      onClick={() => setDeleteTarget(sched)}
                      aria-label={t('common.delete')}
                      className="yuki-pressable yuki-touch-target flex size-8 items-center justify-center rounded-full border-0 bg-transparent hover:bg-[var(--danger-soft)]"
                    >
                      <AppIcon name="trash" size={15} color="var(--text-tertiary)" />
                    </button>
                  </div>
                </BentoCard>
              );
            })
          )}
        </>
      )}

      <GlassConfirmModal
        visible={deleteTarget !== null}
        title={
          deleteTarget
            ? t('common.deleteNamed', { name: deleteTarget.name })
            : t('schedule.delete')
        }
        message={t('schedule.deleteMessage')}
        confirmText={t('common.delete')}
        loading={deleting}
        onConfirm={() => void handleDelete()}
        onCancel={() => setDeleteTarget(null)}
      />
    </div>
  );
}
