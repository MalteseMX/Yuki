import {
  ApiError,
  concentric,
  formatRelativeTime,
  Radii,
  type AssistantWebhook,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { toast } from 'sonner';
import { getDisplayApiBaseUrl, yukiApi } from '@/adapters/api.ts';
import {
  GlassConfirmModal,
  GlassModal,
  MODAL_INNER_RADIUS,
} from '@/components/glass/glass-modal.tsx';
import {
  BentoCard,
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AppleSwitch, GlassInput } from '@/components/ui/glass-input.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const CARD_PAD = 14;
const INNER_RADIUS = concentric(Radii.card, CARD_PAD);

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
    <div className="relative flex h-full flex-col bg-[var(--canvas-base)]">
      <FloatingTopBar
        left={
          <FloatingNavCircle onClick={() => navigate(-1)} ariaLabel={t('common.back')} size={44}>
            <AppIcon name="back" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
        center={t('webhook.title')}
        right={
          <FloatingNavCircle onClick={openCreate} ariaLabel={t('webhook.add')} size={44}>
            <AppIcon name="plus" size={20} color="var(--accent)" />
          </FloatingNavCircle>
        }
      />

      <div className="yuki-scroll yuki-scroll-with-topbar min-h-0 flex-1 overflow-y-auto px-4 pt-[calc(72px+env(safe-area-inset-top,0px))] pb-9">
        <div className="mx-auto flex w-full max-w-[560px] flex-col gap-3">
          {loading ? (
            <div className="flex justify-center pt-20">
              <Loader2 className="size-6 animate-spin text-[var(--accent)]" />
            </div>
          ) : items.length === 0 ? (
            <div className="flex flex-col items-center gap-4 pt-16">
              <div
                className="flex size-[60px] items-center justify-center rounded-[18px]"
                style={{ backgroundColor: 'var(--accent-soft)' }}
              >
                <AppIcon name="link" size={26} color="var(--accent)" />
              </div>
              <p className="text-[14px] font-semibold text-[var(--text-primary)]">
                {t('webhook.empty')}
              </p>
              <button
                type="button"
                onClick={openCreate}
                className="yuki-pressable flex h-[44px] items-center gap-1.5 rounded-full border-0 px-5 text-[13.5px] font-semibold text-white"
                style={{ backgroundColor: 'var(--accent-fill)' }}
              >
                <AppIcon name="plus" size={16} color="#FFFFFF" />
                <span>{t('webhook.addFirst')}</span>
              </button>
            </div>
          ) : (
            items.map((wh) => {
              const fullUrl = buildFullWebhookUrl(wh);
              const active = wh.enabled && !wh.disabledByAdmin;
              return (
                <BentoCard
                  key={wh.id}
                  padding={CARD_PAD}
                  radius={Radii.card}
                  contentClassName="flex flex-col gap-2.5"
                >
                  <div className="flex items-center gap-3">
                    <div
                      className="flex size-[38px] shrink-0 items-center justify-center"
                      style={{
                        borderRadius: INNER_RADIUS,
                        backgroundColor: wh.disabledByAdmin
                          ? 'var(--danger-soft)'
                          : active
                            ? 'var(--accent-soft)'
                            : 'var(--fill-secondary)',
                      }}
                    >
                      <AppIcon
                        name="link"
                        size={18}
                        color={
                          wh.disabledByAdmin
                            ? 'var(--danger)'
                            : active
                              ? 'var(--accent)'
                              : 'var(--text-tertiary)'
                        }
                      />
                    </div>

                    <button
                      type="button"
                      onClick={() => openEdit(wh)}
                      className="min-w-0 flex-1 border-0 bg-transparent p-0 text-left"
                    >
                      <div className="flex items-center gap-1.5">
                        <span className="truncate text-[13.5px] font-semibold text-[var(--text-primary)]">
                          {wh.name}
                        </span>
                        {wh.disabledByAdmin ? (
                          <span
                            className="shrink-0 rounded-full px-2 py-0.5 text-[11px] font-semibold"
                            style={{
                              backgroundColor: 'var(--danger-soft)',
                              color: 'var(--danger)',
                            }}
                          >
                            {t('webhook.adminDisabled')}
                          </span>
                        ) : null}
                      </div>
                      <p className="tabular-nums truncate text-[11.5px] text-[var(--text-secondary)]">
                        {t('webhook.triggerCount', { count: wh.triggerCount })}
                        {wh.lastTriggeredAt
                          ? ` · ${formatRelativeTime(wh.lastTriggeredAt, t, locale)}`
                          : ''}
                      </p>
                    </button>

                    <AppleSwitch
                      checked={active}
                      disabled={wh.disabledByAdmin}
                      onChange={(val) => void handleToggleEnabled(wh, val)}
                      ariaLabel={wh.name}
                    />
                  </div>

                  {wh.description ? (
                    <p className="line-clamp-2 text-[12.5px] leading-[17.5px] text-[var(--text-secondary)]">
                      {wh.description}
                    </p>
                  ) : null}

                  <div className="flex items-center justify-between gap-2.5">
                    <span className="tabular-nums min-w-0 flex-1 truncate font-mono text-[11.5px] text-[var(--text-tertiary)]">
                      {fullUrl}
                    </span>
                    <div className="flex shrink-0 items-center gap-2">
                      <button
                        type="button"
                        onClick={() => void handleCopyUrl(wh)}
                        className="yuki-pressable yuki-touch-target flex min-h-[34px] items-center gap-1.5 border-0 px-3 text-[11.5px] font-semibold"
                        style={{
                          borderRadius: INNER_RADIUS,
                          backgroundColor: 'var(--accent-soft)',
                          color: 'var(--accent)',
                        }}
                      >
                        <AppIcon name="copy" size={14} color="var(--accent)" />
                        <span>{t('webhook.copyUrl')}</span>
                      </button>

                      <button
                        type="button"
                        onClick={() => setRotateTarget(wh)}
                        aria-label={t('webhook.rotate')}
                        className="yuki-pressable yuki-touch-target flex size-[34px] items-center justify-center border-0"
                        style={{
                          borderRadius: INNER_RADIUS,
                          backgroundColor: 'var(--fill-secondary)',
                        }}
                      >
                        <AppIcon name="refresh" size={15} color="var(--text-secondary)" />
                      </button>

                      <button
                        type="button"
                        onClick={() => setDeleteTarget(wh)}
                        aria-label={t('common.delete')}
                        className="yuki-pressable yuki-touch-target flex size-[34px] items-center justify-center border-0"
                        style={{
                          borderRadius: INNER_RADIUS,
                          backgroundColor: 'var(--danger-soft)',
                        }}
                      >
                        <AppIcon name="trash" size={15} color="var(--danger)" />
                      </button>
                    </div>
                  </div>
                </BentoCard>
              );
            })
          )}
        </div>
      </div>

      <GlassModal
        visible={editorOpen}
        onClose={() => setEditorOpen(false)}
        position="bottom"
        ariaLabel={editing ? t('webhook.edit') : t('webhook.add')}
      >
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void handleSave();
          }}
          className="flex flex-col gap-3.5"
        >
          <h2 className="text-[15.5px] font-bold text-[var(--text-primary)]">
            {editing ? t('webhook.edit') : t('webhook.add')}
          </h2>

          <GlassInput
            label={t('common.name')}
            placeholder={t('webhook.nameHint')}
            value={name}
            onChangeText={setName}
            maxLength={80}
          />

          <GlassInput
            label={t('webhook.hint')}
            placeholder={t('webhook.hintPlaceholder')}
            value={description}
            onChangeText={setDescription}
            multiline
            rows={3}
            maxLength={1000}
          />

          {formError ? <p role="alert" className="text-[12px] text-[var(--danger)]">{formError}</p> : null}

          <button
            type="submit"
            disabled={saving}
            className="yuki-pressable mt-1 flex h-[48px] w-full items-center justify-center border-0 text-[13.5px] font-semibold text-white disabled:opacity-50"
            style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
          >
            {saving ? t('common.saving') : t('common.save')}
          </button>
        </form>
      </GlassModal>

      <GlassConfirmModal
        visible={rotateTarget !== null}
        title={t('webhook.rotateConfirm')}
        message={t('webhook.rotateMessage')}
        confirmText={t('webhook.rotate')}
        loading={rotating}
        onConfirm={() => void handleRotate()}
        onCancel={() => setRotateTarget(null)}
      />

      <GlassConfirmModal
        visible={deleteTarget !== null}
        title={
          deleteTarget
            ? t('common.deleteNamed', { name: deleteTarget.name })
            : t('webhook.delete')
        }
        message={t('webhook.deleteMessage')}
        confirmText={t('common.delete')}
        loading={deleting}
        onConfirm={() => void handleDelete()}
        onCancel={() => setDeleteTarget(null)}
      />
    </div>
  );
}
