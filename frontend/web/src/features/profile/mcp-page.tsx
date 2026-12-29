import { ApiError, concentric, Radii, type McpServer, type ToolSpec } from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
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
const SRV_ICON_RADIUS = concentric(Radii.card, CARD_PAD);

function slugifyServerName(name: string): string {
  return name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
}

/**
 * 1:1 Web mirror of frontend/app/src/app/mcp/index.tsx
 */
export function McpPage() {
  const { t } = useAppTranslation();
  const navigate = useNavigate();

  const [servers, setServers] = useState<McpServer[]>([]);
  const [mcpTools, setMcpTools] = useState<ToolSpec[]>([]);
  const [loading, setLoading] = useState(true);

  const [editorOpen, setEditorOpen] = useState(false);
  const [editing, setEditing] = useState<McpServer | null>(null);
  const [name, setName] = useState('');
  const [endpoint, setEndpoint] = useState('');
  const [bearerToken, setBearerToken] = useState('');
  const [customHeaderKey, setCustomHeaderKey] = useState('');
  const [customHeaderVal, setCustomHeaderVal] = useState('');
  const [formError, setFormError] = useState('');
  const [saving, setSaving] = useState(false);

  const [deleteTarget, setDeleteTarget] = useState<McpServer | null>(null);
  const [deleting, setDeleting] = useState(false);

  const loadData = useCallback(async () => {
    try {
      const [srvRes, toolRes] = await Promise.all([
        yukiApi.listMcpServers(),
        yukiApi.listTools().catch(() => ({ items: [] })),
      ]);
      setServers(srvRes.items ?? []);
      setMcpTools((toolRes.items ?? []).filter((tool) => tool.source === 'mcp'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('error.requestFailed'));
    } finally {
      setLoading(false);
    }
  }, [t]);

  useEffect(() => {
    let active = true;
    Promise.all([
      yukiApi.listMcpServers(),
      yukiApi.listTools().catch(() => ({ items: [] })),
    ])
      .then(([srvRes, toolRes]) => {
        if (!active) return;
        setServers(srvRes.items ?? []);
        setMcpTools((toolRes.items ?? []).filter((tool) => tool.source === 'mcp'));
      })
      .catch((err) => {
        if (active) toast.error(err instanceof ApiError ? err.message : t('error.requestFailed'));
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [t]);

  const openCreate = () => {
    setEditing(null);
    setName('');
    setEndpoint('');
    setBearerToken('');
    setCustomHeaderKey('');
    setCustomHeaderVal('');
    setFormError('');
    setEditorOpen(true);
  };

  const openEdit = (srv: McpServer) => {
    setEditing(srv);
    setName(srv.name);
    setEndpoint(srv.endpointOrCmd);
    setBearerToken('');
    setCustomHeaderKey('');
    setCustomHeaderVal('');
    setFormError('');
    setEditorOpen(true);
  };

  const handleToggleEnabled = async (srv: McpServer, next: boolean) => {
    setServers((prev) => prev.map((s) => (s.id === srv.id ? { ...s, enabled: next } : s)));
    try {
      await yukiApi.updateMcpServer(srv.id, { enabled: next });
      const toolRes = await yukiApi.listTools().catch(() => ({ items: [] }));
      setMcpTools((toolRes.items ?? []).filter((tool) => tool.source === 'mcp'));
    } catch {
      setServers((prev) => prev.map((s) => (s.id === srv.id ? { ...s, enabled: !next } : s)));
    }
  };

  const handleSave = async () => {
    if (!name.trim() || !endpoint.trim()) {
      setFormError(t('mcp.required'));
      return;
    }
    const trimmedUrl = endpoint.trim();
    if (!trimmedUrl.startsWith('http://') && !trimmedUrl.startsWith('https://')) {
      setFormError(t('mcp.urlScheme'));
      return;
    }
    const hasKey = Boolean(customHeaderKey.trim());
    const hasVal = Boolean(customHeaderVal.trim());
    if (hasKey !== hasVal) {
      setFormError(t('mcp.headerIncomplete'));
      return;
    }

    const headers: Record<string, string> = {};
    if (bearerToken.trim()) {
      headers.Authorization = bearerToken.trim().startsWith('Bearer ')
        ? bearerToken.trim()
        : `Bearer ${bearerToken.trim()}`;
    }
    if (hasKey && hasVal) {
      headers[customHeaderKey.trim()] = customHeaderVal.trim();
    }

    setFormError('');
    setSaving(true);
    try {
      if (editing) {
        await yukiApi.updateMcpServer(editing.id, {
          name: name.trim(),
          endpointOrCmd: trimmedUrl,
          headers: Object.keys(headers).length > 0 ? headers : undefined,
        });
      } else {
        await yukiApi.createMcpServer({
          name: name.trim(),
          transport: 'http',
          endpointOrCmd: trimmedUrl,
          headers: Object.keys(headers).length > 0 ? headers : undefined,
          enabled: true,
        });
      }
      setEditorOpen(false);
      await loadData();
    } catch (err) {
      setFormError(err instanceof ApiError ? err.message : t('mcp.saveFailed'));
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!deleteTarget) return;
    setDeleting(true);
    try {
      await yukiApi.deleteMcpServer(deleteTarget.id);
      setServers((prev) => prev.filter((s) => s.id !== deleteTarget.id));
      setDeleteTarget(null);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.deleteFailed'));
    } finally {
      setDeleting(false);
    }
  };

  const toolsForServer = (srv: McpServer): string[] => {
    const prefix = `mcp_${slugifyServerName(srv.name)}_`;
    return mcpTools
      .filter((tool) => tool.name.startsWith(prefix))
      .map((tool) =>
        tool.name
          .slice(prefix.length)
          .split(/[_-]+/)
          .filter(Boolean)
          .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
          .join(' '),
      );
  };

  return (
    <div className="relative flex h-full flex-col bg-[var(--canvas-base)]">
      <FloatingTopBar
        left={
          <FloatingNavCircle onClick={() => navigate(-1)} ariaLabel={t('common.back')} size={44}>
            <AppIcon name="back" size={20} color="var(--text-primary)" />
          </FloatingNavCircle>
        }
        center={t('mcp.custom')}
        right={
          <FloatingNavCircle onClick={openCreate} ariaLabel={t('mcp.add')} size={44}>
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
          ) : servers.length === 0 ? (
            <div className="flex flex-col items-center gap-3.5 pt-[72px]">
              <div
                className="flex size-[60px] items-center justify-center rounded-full"
                style={{ backgroundColor: 'var(--purple-soft)' }}
              >
                <AppIcon name="extension" size={26} color="var(--purple)" />
              </div>
              <p className="text-[14px] font-semibold text-[var(--text-primary)]">
                {t('mcp.empty')}
              </p>
              <button
                type="button"
                onClick={openCreate}
                className="yuki-pressable flex h-[44px] items-center justify-center border-0 px-6 text-[13px] font-semibold text-white"
                style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
              >
                {t('mcp.add')}
              </button>
            </div>
          ) : (
            servers.map((srv) => {
              const discovered = toolsForServer(srv);
              return (
                <BentoCard key={srv.id} padding={CARD_PAD} radius={Radii.card}>
                  <div className="flex items-center gap-3">
                    <div
                      className="flex size-[40px] shrink-0 items-center justify-center"
                      style={{
                        borderRadius: SRV_ICON_RADIUS,
                        backgroundColor: 'var(--purple-soft)',
                      }}
                    >
                      <AppIcon name="extension" size={20} color="var(--purple)" />
                    </div>
                    <button
                      type="button"
                      onClick={() => openEdit(srv)}
                      className="min-w-0 flex-1 border-0 bg-transparent p-0 text-left"
                    >
                      <div className="flex items-center gap-1.5">
                        <span className="truncate text-[13.5px] font-semibold text-[var(--text-primary)]">
                          {srv.name}
                        </span>
                        {srv.hasAuth ? (
                          <span
                            className="inline-flex shrink-0 items-center gap-1 rounded-full px-2 py-0.5 text-[11px] font-semibold"
                            style={{
                              backgroundColor: 'var(--success-soft)',
                              color: 'var(--success)',
                            }}
                          >
                            <AppIcon name="lock" size={11} color="var(--success)" />
                            {t('mcp.authorized')}
                          </span>
                        ) : null}
                      </div>
                      <p className="truncate text-[12px] text-[var(--text-secondary)]">
                        {srv.endpointOrCmd}
                      </p>
                    </button>

                    <div className="flex shrink-0 items-center gap-2">
                      <AppleSwitch
                        checked={srv.enabled}
                        onChange={(val) => void handleToggleEnabled(srv, val)}
                        ariaLabel={srv.name}
                      />
                      <button
                        type="button"
                        onClick={() => setDeleteTarget(srv)}
                        aria-label={t('common.delete')}
                        className="yuki-pressable yuki-touch-target flex size-8 items-center justify-center rounded-full border-0 bg-transparent hover:bg-[var(--danger-soft)]"
                      >
                        <AppIcon name="trash" size={15} color="var(--text-tertiary)" />
                      </button>
                    </div>
                  </div>

                  {discovered.length > 0 ? (
                    <div className="mt-2.5 flex flex-wrap gap-1.5">
                      {discovered.slice(0, 8).map((toolName, i) => (
                        <span
                          key={i}
                          className="rounded-full bg-[var(--fill-secondary)] px-2.5 py-0.5 text-[11.5px] font-medium text-[var(--text-secondary)]"
                        >
                          {toolName}
                        </span>
                      ))}
                    </div>
                  ) : null}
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
        ariaLabel={editing ? t('mcp.edit') : t('mcp.add')}
      >
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void handleSave();
          }}
          className="yuki-scroll flex max-h-[75dvh] flex-col gap-3.5 overflow-y-auto"
        >
          <h2 className="text-center text-[15.5px] font-bold text-[var(--text-primary)]">
            {editing ? t('mcp.edit') : t('mcp.add')}
          </h2>

          <GlassInput
            label={t('common.name')}
            placeholder={t('mcp.nameHint')}
            value={name}
            onChangeText={setName}
          />
          <GlassInput
            label={t('mcp.url')}
            placeholder="https://mcp.example.com/sse"
            type="url"
            value={endpoint}
            onChangeText={setEndpoint}
          />
          <GlassInput
            label={t('mcp.token')}
            placeholder={editing?.hasAuth ? t('mcp.keepSecret') : t('mcp.secretHint')}
            type="password"
            autoComplete="off"
            value={bearerToken}
            onChangeText={setBearerToken}
          />
          <div className="grid grid-cols-2 gap-2.5">
            <GlassInput
              label={t('mcp.header')}
              placeholder={t('mcp.headerHint')}
              value={customHeaderKey}
              onChangeText={setCustomHeaderKey}
            />
            <GlassInput
              label={t('mcp.headerValue')}
              placeholder={t('common.optional')}
              type="password"
              autoComplete="off"
              value={customHeaderVal}
              onChangeText={setCustomHeaderVal}
            />
          </div>

          {formError ? (
            <p role="alert" className="text-center text-[12px] text-[var(--danger)]">{formError}</p>
          ) : null}

          <button
            type="submit"
            disabled={saving}
            className="yuki-pressable flex h-[48px] w-full items-center justify-center border-0 text-[13.5px] font-semibold text-white disabled:opacity-50"
            style={{ borderRadius: MODAL_INNER_RADIUS, backgroundColor: 'var(--accent-fill)' }}
          >
            {saving ? t('common.saving') : t('common.save')}
          </button>
        </form>
      </GlassModal>

      <GlassConfirmModal
        visible={deleteTarget !== null}
        title={
          deleteTarget ? t('common.deleteNamed', { name: deleteTarget.name }) : t('common.delete')
        }
        message={t('mcp.deleteMessage')}
        confirmText={t('common.delete')}
        loading={deleting}
        onConfirm={() => void handleDelete()}
        onCancel={() => setDeleteTarget(null)}
      />
    </div>
  );
}
