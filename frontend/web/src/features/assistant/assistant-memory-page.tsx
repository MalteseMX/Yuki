import { ApiError, Radii, type CoreMemoryEntry, type CoreMemorySection } from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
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
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export function AssistantMemoryPage() {
  const { t } = useAppTranslation();
  const { id: assistantId } = useParams<{ id: string }>();
  const navigate = useNavigate();

  const [sections, setSections] = useState<CoreMemorySection[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<CoreMemoryEntry | null>(null);
  const [deleting, setDeleting] = useState(false);

  const loadMemory = useCallback(async () => {
    if (!assistantId) return;
    try {
      const tree = await yukiApi.getCoreMemory(assistantId);
      setSections((tree.sections ?? []).filter((s) => (s.entries?.length ?? 0) > 0));
      setLoadFailed(false);
    } catch (err) {
      setLoadFailed(true);
      toast.error(err instanceof ApiError ? err.message : t('error.requestFailed'));
    } finally {
      setLoading(false);
    }
  }, [assistantId, t]);

  useEffect(() => {
    if (!assistantId) return;
    let active = true;
    yukiApi
      .getCoreMemory(assistantId)
      .then((tree) => {
        if (!active) return;
        setSections((tree.sections ?? []).filter((s) => (s.entries?.length ?? 0) > 0));
        setLoadFailed(false);
      })
      .catch((err) => {
        if (!active) return;
        setLoadFailed(true);
        toast.error(err instanceof ApiError ? err.message : t('error.requestFailed'));
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [assistantId, t]);

  const handleConfirmDelete = async () => {
    if (!assistantId || !deleteTarget) return;
    setDeleting(true);
    try {
      await yukiApi.deleteCoreMemoryEntry(assistantId, deleteTarget.id);
      setDeleteTarget(null);
      await loadMemory();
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
        center={t('assistant.memory')}
      />

      <div className="yuki-scroll yuki-scroll-with-topbar min-h-0 flex-1 overflow-y-auto px-4 pt-[calc(72px+env(safe-area-inset-top,0px))] pb-9">
        <div className="mx-auto flex w-full max-w-[560px] flex-col gap-3">
          {loading ? (
            <div className="flex justify-center py-16">
              <Loader2 className="size-6 animate-spin text-[var(--accent)]" />
            </div>
          ) : loadFailed && sections.length === 0 ? (
            <div className="flex flex-col items-center gap-3 pt-[72px]">
              <div
                className="flex size-[60px] items-center justify-center rounded-full"
                style={{ backgroundColor: 'var(--danger-soft)' }}
              >
                <AppIcon name="refresh" size={24} color="var(--danger)" />
              </div>
              <p className="text-[16px] font-semibold text-[var(--text-primary)]">
                {t('error.requestFailed')}
              </p>
              <button
                type="button"
                onClick={() => {
                  setLoading(true);
                  void loadMemory();
                }}
                className="yuki-pressable mt-1 h-[40px] border-0 px-5 text-[14px] font-semibold text-white"
                style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
              >
                {t('error.reload')}
              </button>
            </div>
          ) : sections.length === 0 ? (
            <div className="flex flex-col items-center gap-3 pt-[72px]">
              <div
                className="flex size-[60px] items-center justify-center rounded-full"
                style={{ backgroundColor: 'var(--success-soft)' }}
              >
                <AppIcon name="brain" size={26} color="var(--success)" />
              </div>
              <p className="text-[16px] font-semibold text-[var(--text-primary)]">
                {t('memory.empty')}
              </p>
            </div>
          ) : (
            sections.map((sec) => (
              <div key={sec.id} className="flex flex-col gap-2">
                <p className="ml-3 text-[13px] font-semibold text-[var(--text-secondary)]">
                  {sec.title}
                </p>
                <BentoCard padding={0} radius={Radii.card} contentClassName="py-1">
                  {(sec.entries ?? []).map((entry) => (
                    <div
                      key={entry.id}
                      className="flex items-start justify-between gap-3 px-4 py-3"
                    >
                      <p className="min-w-0 flex-1 text-[14.5px] leading-[21px] text-[var(--text-primary)]">
                        {entry.content}
                      </p>
                      <button
                        type="button"
                        onClick={() => setDeleteTarget(entry)}
                        aria-label={t('memory.remove')}
                        className="yuki-pressable yuki-touch-target flex size-8 shrink-0 items-center justify-center rounded-full border-0 bg-transparent hover:bg-[var(--danger-soft)]"
                      >
                        <AppIcon name="trash" size={16} color="var(--text-tertiary)" />
                      </button>
                    </div>
                  ))}
                </BentoCard>
              </div>
            ))
          )}
        </div>
      </div>

      <GlassConfirmModal
        visible={deleteTarget !== null}
        title={t('memory.forget')}
        message={t('memory.forgetMessage')}
        confirmText={t('memory.remove')}
        loading={deleting}
        onConfirm={() => void handleConfirmDelete()}
        onCancel={() => setDeleteTarget(null)}
      />
    </div>
  );
}
