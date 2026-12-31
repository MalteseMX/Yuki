import { ApiError, type CoreMemoryEntry, type CoreMemorySection } from '@yuki/core';
import { Brain, Loader2, RefreshCw, Trash2 } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { EmptyState } from '@/components/common/empty-state.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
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
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar title={t('assistant.memory')} onBack={() => navigate(-1)} />

      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto flex w-full max-w-2xl flex-col gap-4">
          {loading ? (
            <div className="flex justify-center py-16">
              <Loader2 className="size-6 animate-spin text-(--accent)" />
            </div>
          ) : loadFailed && sections.length === 0 ? (
            <EmptyState
              icon={<RefreshCw className="size-5 text-(--status-danger-fg)" />}
              title={t('error.requestFailed')}
              action={
                <Button
                  type="button"
                  onClick={() => {
                    setLoading(true);
                    void loadMemory();
                  }}
                >
                  {t('error.reload')}
                </Button>
              }
            />
          ) : sections.length === 0 ? (
            <EmptyState
              icon={<Brain className="size-5 text-(--status-success-fg)" />}
              title={t('memory.empty')}
            />
          ) : (
            sections.map((sec) => (
              <Card key={sec.id}>
                <CardHeader>
                  <CardTitle>{sec.title}</CardTitle>
                </CardHeader>
                <CardContent className="divide-y divide-(--border-subtle) p-0">
                  {(sec.entries ?? []).map((entry) => (
                    <div
                      key={entry.id}
                      className="group flex items-start justify-between gap-3 px-5 py-3.5 transition-colors hover:bg-(--fill-1)"
                    >
                      <p className="min-w-0 flex-1 text-[13.5px] leading-relaxed text-foreground">
                        {entry.content}
                      </p>
                      <Button
                        type="button"
                        variant="ghost"
                        size="icon-xs"
                        onClick={() => setDeleteTarget(entry)}
                        aria-label={t('memory.remove')}
                        className="shrink-0 text-(--label-3) hover:bg-(--status-danger-bg) hover:text-(--status-danger-fg)"
                      >
                        <Trash2 className="size-3.5" />
                      </Button>
                    </div>
                  ))}
                </CardContent>
              </Card>
            ))
          )}
        </div>
      </div>

      <ConfirmDialog
        open={deleteTarget !== null}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null);
        }}
        title={t('memory.forget')}
        description={t('memory.forgetMessage')}
        confirmLabel={t('memory.remove')}
        cancelLabel={t('common.cancel')}
        loading={deleting}
        onConfirm={handleConfirmDelete}
      />
    </div>
  );
}
