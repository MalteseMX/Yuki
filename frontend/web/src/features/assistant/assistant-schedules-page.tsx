import {
  ApiError,
  formatScheduleHuman,
  getSchedulePresets,
  Radii,
  type AssistantSchedule,
  type SchedulePreset,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { GlassConfirmModal } from '@/components/glass/glass-modal.tsx';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AppleSwitch } from '@/components/ui/glass-input.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

/**
 * 1:1 Web mirror of frontend/app/src/app/assistant/[id]/schedules.tsx
 */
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
    <div className="relative flex h-full flex-col bg-[var(--canvas-base)]">
      <FloatingTopBar
        left={
          <FloatingNavCircle onClick={() => navigate(-1)} ariaLabel={t('common.back')} size={44}>
            <AppIcon name="back" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
        center={t('schedule.title')}
        right={
          <FloatingNavCircle onClick={() => openCreate()} ariaLabel={t('schedule.add')} size={44}>
            <AppIcon name="plus" size={20} color="var(--accent)" />
          </FloatingNavCircle>
        }
      />

      <div className="yuki-scroll yuki-scroll-with-topbar min-h-0 flex-1 overflow-y-auto px-4 pt-[calc(72px+env(safe-area-inset-top,0px))] pb-9">
        <div className="mx-auto flex w-full max-w-[560px] flex-col gap-3">
          {loading ? (
            <div className="flex justify-center py-16">
              <Loader2 className="size-6 animate-spin text-[var(--accent)]" />
            </div>
          ) : items.length === 0 ? (
            <div className="flex flex-col items-center gap-3.5 pt-8">
              <div
                className="flex size-[60px] items-center justify-center rounded-full"
                style={{ backgroundColor: 'var(--warning-soft)' }}
              >
                <AppIcon name="clock" size={26} color="var(--warning)" />
              </div>
              <p className="text-[14px] font-semibold text-[var(--text-primary)]">
                {t('schedule.empty')}
              </p>

              <div className="mt-1 flex w-full flex-col gap-2.5">
                {getSchedulePresets(t).map((preset) => (
                  <button
                    key={preset.id}
                    type="button"
                    onClick={() => openCreate(preset)}
                    className="yuki-pressable flex w-full items-center justify-between gap-3 border-0 bg-[var(--card-surface)] px-4 py-3.5 text-left"
                    style={{ borderRadius: Radii.card }}
                  >
                    <div className="min-w-0 flex-1">
                      <p className="text-[13.5px] font-semibold text-[var(--text-primary)]">
                        {preset.label}
                      </p>
                      <p className="mt-0.5 truncate text-[12px] text-[var(--text-secondary)]">
                        {preset.prompt}
                      </p>
                    </div>
                    <AppIcon name="plus" size={18} color="var(--accent)" />
                  </button>
                ))}
              </div>

              <button
                type="button"
                onClick={() => openCreate()}
                className="yuki-pressable mt-1 flex h-[44px] items-center justify-center border-0 px-5 text-[13px] font-semibold text-white"
                style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
              >
                {t('schedule.add')}
              </button>
            </div>
          ) : (
            items.map((sched) => (
              <BentoCard
                key={sched.id}
                padding={14}
                radius={Radii.card}
                className="group relative"
              >
                <div className="flex items-start justify-between gap-3">
                  <button
                    type="button"
                    onClick={() => openEdit(sched)}
                    className="min-w-0 flex-1 border-0 bg-transparent p-0 text-left"
                  >
                    <p
                      className="tabular-nums text-[16px] font-bold"
                      style={{
                        color: sched.enabled ? 'var(--text-primary)' : 'var(--text-tertiary)',
                      }}
                    >
                      {formatScheduleHuman(sched, t, locale)}
                    </p>
                    <p className="mt-0.5 text-[13.5px] font-semibold text-[var(--text-primary)]">
                      {sched.name}
                    </p>
                    <p className="mt-2 line-clamp-2 text-[12.5px] leading-[17.5px] text-[var(--text-secondary)]">
                      {sched.promptPayload}
                    </p>
                  </button>

                  <div className="flex shrink-0 flex-col items-end gap-2">
                    <AppleSwitch
                      checked={sched.enabled}
                      onChange={(val) => void handleToggleEnabled(sched, val)}
                      ariaLabel={sched.name}
                    />
                    <button
                      type="button"
                      onClick={() => setDeleteTarget(sched)}
                      aria-label={t('common.delete')}
                      className="yuki-pressable yuki-touch-target flex size-8 items-center justify-center rounded-full border-0 bg-transparent hover:bg-[var(--danger-soft)]"
                    >
                      <AppIcon name="trash" size={15} color="var(--text-tertiary)" />
                    </button>
                  </div>
                </div>
              </BentoCard>
            ))
          )}
        </div>
      </div>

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
