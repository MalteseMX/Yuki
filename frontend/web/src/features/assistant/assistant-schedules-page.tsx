import {
  ApiError,
  formatScheduleHuman,
  getSchedulePresets,
  type AssistantSchedule,
  type SchedulePreset,
} from '@yuki/core';
import { Clock, Loader2, Pencil, Plus, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { EmptyState } from '@/components/common/empty-state.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent } from '@/components/ui/card.tsx';
import { Switch } from '@/components/ui/switch.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { cn } from '@/lib/cn.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export function AssistantSchedulesPage() {
  const { t, locale } = useAppTranslation();
  const { id: assistantId } = useParams<{ id: string }>();
  const navigate = useNavigate();

  const [items, setItems] = useState<AssistantSchedule[]>([]);
  const [loading, setLoading] = useState(true);
  const [deleteTarget, setDeleteTarget] = useState<AssistantSchedule | null>(null);
  const [deleting, setDeleting] = useState(false);

  useEffect(() => {
    if (!assistantId) return;
    let active = true;
    yukiApi
      .listSchedules(assistantId)
      .then((res) => {
        if (active) setItems(res.items ?? []);
      })
      .catch((err) => {
        if (active) toast.error(err instanceof ApiError ? err.message : t('schedule.loadFailed'));
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [assistantId, t]);

  const openCreate = (preset?: SchedulePreset) => {
    if (!assistantId) return;
    const qs = new URLSearchParams({ assistantId, locked: '1' });
    if (preset) qs.set('presetId', preset.id);
    navigate(`/schedule/editor?${qs.toString()}`);
  };

  const openEdit = (sched: AssistantSchedule) => {
    const qs = new URLSearchParams({
      scheduleId: sched.id,
      assistantId: sched.assistantId,
      locked: '1',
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
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar
        title={t('schedule.title')}
        onBack={() => navigate(-1)}
        actions={
          <Button type="button" size="sm" onClick={() => openCreate()}>
            <Plus className="size-3.5" />
            {t('schedule.add')}
          </Button>
        }
      />

      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto flex w-full max-w-2xl flex-col gap-4">
          {loading ? (
            <div className="flex justify-center py-16">
              <Loader2 className="size-6 animate-spin text-(--accent)" />
            </div>
          ) : items.length === 0 ? (
            <div className="space-y-4">
              <EmptyState
                icon={<Clock className="size-5 text-(--status-warning-fg)" />}
                title={t('schedule.empty')}
                action={
                  <Button type="button" onClick={() => openCreate()}>
                    <Plus className="size-4" />
                    {t('schedule.add')}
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
          ) : (
            <Card>
              <CardContent className="divide-y divide-(--border-subtle) p-0">
                {items.map((sched) => (
                  <div
                    key={sched.id}
                    className="flex items-start justify-between gap-4 px-5 py-4 transition-colors hover:bg-(--fill-1)"
                  >
                    <button
                      type="button"
                      onClick={() => openEdit(sched)}
                      className="min-w-0 flex-1 border-0 bg-transparent p-0 text-left"
                    >
                      <p
                        className={cn(
                          'tabular-nums text-[15px] font-semibold',
                          sched.enabled ? 'text-foreground' : 'text-(--label-3)',
                        )}
                      >
                        {formatScheduleHuman(sched, t, locale)}
                      </p>
                      <p className="mt-0.5 text-[13.5px] font-medium text-foreground">
                        {sched.name}
                      </p>
                      <p className="mt-1 line-clamp-2 text-[12.5px] text-muted-foreground">
                        {sched.promptPayload}
                      </p>
                    </button>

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
                ))}
              </CardContent>
            </Card>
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
