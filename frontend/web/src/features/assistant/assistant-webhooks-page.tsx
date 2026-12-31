import { ApiError, formatRelativeTime, type AssistantWebhook } from '@yuki/core';
import { Copy, Link2, Loader2, Pencil, Plus, RefreshCw, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { toast } from 'sonner';
import { getDisplayApiBaseUrl, yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { EmptyState } from '@/components/common/empty-state.tsx';
import { FormField } from '@/components/common/form-field.tsx';
import { StatusBadge } from '@/components/common/status-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent } from '@/components/ui/card.tsx';
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog.tsx';
import { Input } from '@/components/ui/input.tsx';
import { Switch } from '@/components/ui/switch.tsx';
import { Textarea } from '@/components/ui/textarea.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

function buildFullWebhookUrl(wh: AssistantWebhook): string {
  const base = getDisplayApiBaseUrl().replace(/\/+$/, '');
  if (wh.path) {
    return `${base}${wh.path.startsWith('/') ? wh.path : `/${wh.path}`}`;
  }
  if (wh.token) {
    return `${base}/api/v1/hooks/${wh.token}`;
  }
  return `${base}/api/v1/hooks/${wh.tokenPrefix}…`;
}

export function AssistantWebhooksPage() {
  const { t, locale } = useAppTranslation();
  const { id: assistantId } = useParams<{ id: string }>();
  const navigate = useNavigate();

  const [items, setItems] = useState<AssistantWebhook[]>([]);
  const [loading, setLoading] = useState(true);

  const [editorOpen, setEditorOpen] = useState(false);
  const [editing, setEditing] = useState<AssistantWebhook | null>(null);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [formError, setFormError] = useState('');
  const [saving, setSaving] = useState(false);

  const [rotateTarget, setRotateTarget] = useState<AssistantWebhook | null>(null);
  const [rotating, setRotating] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<AssistantWebhook | null>(null);
  const [deleting, setDeleting] = useState(false);

  useEffect(() => {
    if (!assistantId) return;
    let active = true;
    yukiApi
      .listWebhooks(assistantId)
      .then((res) => {
        if (active) setItems(res.items ?? []);
      })
      .catch((err) => {
        if (active) toast.error(err instanceof ApiError ? err.message : t('webhook.loadFailed'));
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [assistantId, t]);

  const openCreate = () => {
    setEditing(null);
    setName('');
    setDescription('');
    setFormError('');
    setEditorOpen(true);
  };

  const openEdit = (wh: AssistantWebhook) => {
    setEditing(wh);
    setName(wh.name);
    setDescription(wh.description ?? '');
    setFormError('');
    setEditorOpen(true);
  };

  const handleSave = async () => {
    if (!assistantId || saving) return;
    const trimmedName = name.trim();
    if (!trimmedName) {
      setFormError(t('webhook.nameRequired'));
      return;
    }
    setSaving(true);
    setFormError('');
    try {
      if (editing) {
        const updated = await yukiApi.updateWebhook(editing.id, {
          name: trimmedName,
          description: description.trim(),
        });
        setItems((prev) => prev.map((w) => (w.id === updated.id ? updated : w)));
      } else {
        const created = await yukiApi.createWebhook(assistantId, {
          name: trimmedName,
          description: description.trim(),
        });
        setItems((prev) => [created, ...prev]);
      }
      setEditorOpen(false);
    } catch (err) {
      setFormError(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setSaving(false);
    }
  };

  const handleToggleEnabled = async (wh: AssistantWebhook, next: boolean) => {
    if (wh.disabledByAdmin) return;
    setItems((prev) => prev.map((w) => (w.id === wh.id ? { ...w, enabled: next } : w)));
    try {
      const updated = await yukiApi.updateWebhook(wh.id, { enabled: next });
      setItems((prev) => prev.map((w) => (w.id === updated.id ? updated : w)));
    } catch (err) {
      setItems((prev) => prev.map((w) => (w.id === wh.id ? { ...w, enabled: !next } : w)));
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    }
  };

  const handleCopyUrl = async (wh: AssistantWebhook) => {
    const fullUrl = buildFullWebhookUrl(wh);
    await navigator.clipboard?.writeText(fullUrl);
    toast.success(t('webhook.copied'));
  };

  const handleRotate = async () => {
    if (!rotateTarget || rotating) return;
    setRotating(true);
    try {
      const updated = await yukiApi.rotateWebhook(rotateTarget.id);
      setItems((prev) => prev.map((w) => (w.id === updated.id ? updated : w)));
      setRotateTarget(null);
      toast.success(t('webhook.rotated'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('error.requestFailed'));
    } finally {
      setRotating(false);
    }
  };

  const handleDelete = async () => {
    if (!deleteTarget || deleting) return;
    setDeleting(true);
    try {
      await yukiApi.deleteWebhook(deleteTarget.id);
      setItems((prev) => prev.filter((w) => w.id !== deleteTarget.id));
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
        title={t('webhook.title')}
        onBack={() => navigate(-1)}
        actions={
          <Button type="button" size="sm" onClick={openCreate}>
            <Plus className="size-3.5" />
            {t('webhook.add')}
          </Button>
        }
      />

      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto flex w-full max-w-2xl flex-col gap-3.5">
          {loading ? (
            <div className="flex justify-center py-16">
              <Loader2 className="size-6 animate-spin text-(--accent)" />
            </div>
          ) : items.length === 0 ? (
            <EmptyState
              icon={<Link2 className="size-5 text-(--accent)" />}
              title={t('webhook.empty')}
              action={
                <Button type="button" onClick={openCreate}>
                  <Plus className="size-4" />
                  {t('webhook.addFirst')}
                </Button>
              }
            />
          ) : (
            items.map((wh) => {
              const fullUrl = buildFullWebhookUrl(wh);
              const active = wh.enabled && !wh.disabledByAdmin;
              return (
                <Card key={wh.id}>
                  <CardContent className="space-y-3">
                    <div className="flex items-start justify-between gap-3">
                      <div className="min-w-0 flex-1">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="truncate text-[14px] font-semibold text-foreground">
                            {wh.name}
                          </span>
                          {wh.disabledByAdmin ? (
                            <StatusBadge label={t('webhook.adminDisabled')} tone="destructive" />
                          ) : null}
                        </div>
                        <p className="mt-0.5 tabular-nums text-[12px] text-muted-foreground">
                          {t('webhook.triggerCount', { count: wh.triggerCount })}
                          {wh.lastTriggeredAt
                            ? ` · ${formatRelativeTime(wh.lastTriggeredAt, t, locale)}`
                            : ''}
                        </p>
                      </div>

                      <div className="flex shrink-0 items-center gap-2">
                        <Switch
                          checked={active}
                          disabled={wh.disabledByAdmin}
                          onCheckedChange={(val) => void handleToggleEnabled(wh, val)}
                          aria-label={wh.name}
                        />
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon-xs"
                          onClick={() => openEdit(wh)}
                          aria-label={t('webhook.edit')}
                        >
                          <Pencil className="size-3.5" />
                        </Button>
                      </div>
                    </div>

                    {wh.description ? (
                      <p className="text-[12.5px] leading-relaxed text-muted-foreground">
                        {wh.description}
                      </p>
                    ) : null}

                    <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl bg-(--fill-1) px-3 py-2">
                      <code className="min-w-0 flex-1 truncate font-mono text-[11.5px] text-muted-foreground">
                        {fullUrl}
                      </code>
                      <div className="flex shrink-0 items-center gap-1.5">
                        <Button
                          type="button"
                          size="xs"
                          variant="secondary"
                          onClick={() => void handleCopyUrl(wh)}
                        >
                          <Copy className="size-3" />
                          {t('webhook.copyUrl')}
                        </Button>
                        <Button
                          type="button"
                          size="icon-xs"
                          variant="ghost"
                          onClick={() => setRotateTarget(wh)}
                          aria-label={t('webhook.rotate')}
                          title={t('webhook.rotate')}
                        >
                          <RefreshCw className="size-3.5" />
                        </Button>
                        <Button
                          type="button"
                          size="icon-xs"
                          variant="ghost"
                          onClick={() => setDeleteTarget(wh)}
                          aria-label={t('common.delete')}
                          title={t('common.delete')}
                          className="text-(--label-3) hover:bg-(--status-danger-bg) hover:text-(--status-danger-fg)"
                        >
                          <Trash2 className="size-3.5" />
                        </Button>
                      </div>
                    </div>
                  </CardContent>
                </Card>
              );
            })
          )}
        </div>
      </div>

      {/* Create / Edit Webhook Dialog */}
      <Dialog open={editorOpen} onOpenChange={setEditorOpen}>
        <DialogContent className="max-w-md">
          <DialogHeader>
            <DialogTitle>{editing ? t('webhook.edit') : t('webhook.add')}</DialogTitle>
          </DialogHeader>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void handleSave();
            }}
            className="space-y-4"
          >
            <FormField htmlFor="webhook-name" label={t('common.name')} required>
              <Input
                id="webhook-name"
                placeholder={t('webhook.nameHint')}
                value={name}
                onChange={(e) => setName(e.target.value)}
                maxLength={80}
              />
            </FormField>

            <FormField htmlFor="webhook-hint" label={t('webhook.hint')}>
              <Textarea
                id="webhook-hint"
                placeholder={t('webhook.hintPlaceholder')}
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                rows={3}
                maxLength={1000}
              />
            </FormField>

            {formError ? (
              <p role="alert" className="text-[12px] font-medium text-(--status-danger-fg)">
                {formError}
              </p>
            ) : null}

            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setEditorOpen(false)}>
                {t('common.cancel')}
              </Button>
              <Button type="submit" disabled={saving}>
                {saving ? t('common.saving') : t('common.save')}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <ConfirmDialog
        open={rotateTarget !== null}
        onOpenChange={(open) => {
          if (!open) setRotateTarget(null);
        }}
        title={t('webhook.rotateConfirm')}
        description={t('webhook.rotateMessage')}
        confirmLabel={t('webhook.rotate')}
        cancelLabel={t('common.cancel')}
        destructive={false}
        loading={rotating}
        onConfirm={handleRotate}
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null);
        }}
        title={
          deleteTarget
            ? t('common.deleteNamed', { name: deleteTarget.name })
            : t('webhook.delete')
        }
        description={t('webhook.deleteMessage')}
        confirmLabel={t('common.delete')}
        cancelLabel={t('common.cancel')}
        loading={deleting}
        onConfirm={handleDelete}
      />
    </div>
  );
}
