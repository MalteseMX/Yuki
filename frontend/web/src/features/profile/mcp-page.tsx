import { ApiError, type McpServer, type ToolSpec } from '@yuki/core';
import { Loader2, Lock, Pencil, Plug, Plus, Trash2 } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { EmptyState } from '@/components/common/empty-state.tsx';
import { FormField } from '@/components/common/form-field.tsx';
import { StatusBadge } from '@/components/common/status-badge.tsx';
import { Badge } from '@/components/ui/badge.tsx';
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
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

function slugifyServerName(name: string): string {
  return name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
}

interface McpPageProps {
  embedded?: boolean;
}

export function McpPage({ embedded = false }: McpPageProps) {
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

  const content = (
    <div className="space-y-4">
      {embedded ? (
        <div className="flex items-center justify-between gap-3">
          <div>
            <h2 className="text-[16px] font-semibold text-foreground">{t('mcp.custom')}</h2>
            <p className="text-[12.5px] text-muted-foreground">{t('mcp.extensions')}</p>
          </div>
          <Button type="button" size="sm" onClick={openCreate}>
            <Plus className="size-3.5" />
            {t('mcp.add')}
          </Button>
        </div>
      ) : null}

      {loading ? (
        <div className="flex justify-center py-14">
          <Loader2 className="size-6 animate-spin text-(--accent)" />
        </div>
      ) : servers.length === 0 ? (
        <Card>
          <CardContent className="p-0">
            <EmptyState
              icon={<Plug className="size-5 text-(--purple)" />}
              title={t('mcp.empty')}
              action={
                <Button type="button" onClick={openCreate}>
                  <Plus className="size-4" />
                  {t('mcp.add')}
                </Button>
              }
            />
          </CardContent>
        </Card>
      ) : (
        <div className="space-y-3">
          {servers.map((srv) => {
            const discovered = toolsForServer(srv);
            return (
              <Card key={srv.id}>
                <CardContent className="space-y-3">
                  <div className="flex items-center gap-3">
                    <span className="flex size-9 shrink-0 items-center justify-center rounded-xl bg-(--purple-soft) text-(--purple)">
                      <Plug className="size-4" />
                    </span>

                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="truncate text-[14px] font-semibold text-foreground">
                          {srv.name}
                        </span>
                        {srv.hasAuth ? (
                          <StatusBadge label={t('mcp.authorized')} tone="success" />
                        ) : null}
                      </div>
                      <p className="truncate font-mono text-[12px] text-muted-foreground">
                        {srv.endpointOrCmd}
                      </p>
                    </div>

                    <div className="flex shrink-0 items-center gap-2">
                      <Switch
                        checked={srv.enabled}
                        onCheckedChange={(val) => void handleToggleEnabled(srv, val)}
                        aria-label={srv.name}
                      />
                      <Button
                        type="button"
                        variant="ghost"
                        size="icon-xs"
                        onClick={() => openEdit(srv)}
                        aria-label={t('mcp.edit')}
                      >
                        <Pencil className="size-3.5" />
                      </Button>
                      <Button
                        type="button"
                        variant="ghost"
                        size="icon-xs"
                        onClick={() => setDeleteTarget(srv)}
                        aria-label={t('common.delete')}
                        className="text-(--label-3) hover:bg-(--status-danger-bg) hover:text-(--status-danger-fg)"
                      >
                        <Trash2 className="size-3.5" />
                      </Button>
                    </div>
                  </div>

                  {discovered.length > 0 ? (
                    <div className="flex flex-wrap gap-1.5">
                      {discovered.slice(0, 10).map((toolName, i) => (
                        <Badge key={i} variant="secondary">
                          {toolName}
                        </Badge>
                      ))}
                    </div>
                  ) : null}
                </CardContent>
              </Card>
            );
          })}
        </div>
      )}

      {/* Create / Edit MCP Dialog */}
      <Dialog open={editorOpen} onOpenChange={setEditorOpen}>
        <DialogContent className="max-w-md">
          <DialogHeader>
            <DialogTitle>{editing ? t('mcp.edit') : t('mcp.add')}</DialogTitle>
          </DialogHeader>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void handleSave();
            }}
            className="space-y-4"
          >
            <FormField htmlFor="mcp-name" label={t('common.name')} required>
              <Input
                id="mcp-name"
                placeholder={t('mcp.nameHint')}
                value={name}
                onChange={(e) => setName(e.target.value)}
              />
            </FormField>

            <FormField htmlFor="mcp-url" label={t('mcp.url')} required>
              <Input
                id="mcp-url"
                type="url"
                spellCheck={false}
                placeholder="https://mcp.example.com/sse"
                value={endpoint}
                onChange={(e) => setEndpoint(e.target.value)}
              />
            </FormField>

            <FormField htmlFor="mcp-token" label={t('mcp.token')}>
              <div className="relative">
                <Input
                  id="mcp-token"
                  type="password"
                  autoComplete="off"
                  placeholder={editing?.hasAuth ? t('mcp.keepSecret') : t('mcp.secretHint')}
                  value={bearerToken}
                  onChange={(e) => setBearerToken(e.target.value)}
                  className="pr-9"
                />
                <Lock className="pointer-events-none absolute top-1/2 right-3 size-3.5 -translate-y-1/2 text-(--label-3)" />
              </div>
            </FormField>

            <div className="grid grid-cols-2 gap-3">
              <FormField htmlFor="mcp-header-key" label={t('mcp.header')}>
                <Input
                  id="mcp-header-key"
                  placeholder={t('mcp.headerHint')}
                  value={customHeaderKey}
                  onChange={(e) => setCustomHeaderKey(e.target.value)}
                />
              </FormField>
              <FormField htmlFor="mcp-header-val" label={t('mcp.headerValue')}>
                <Input
                  id="mcp-header-val"
                  type="password"
                  autoComplete="off"
                  placeholder={t('common.optional')}
                  value={customHeaderVal}
                  onChange={(e) => setCustomHeaderVal(e.target.value)}
                />
              </FormField>
            </div>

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
        open={deleteTarget !== null}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null);
        }}
        title={
          deleteTarget ? t('common.deleteNamed', { name: deleteTarget.name }) : t('common.delete')
        }
        description={t('mcp.deleteMessage')}
        confirmLabel={t('common.delete')}
        cancelLabel={t('common.cancel')}
        loading={deleting}
        onConfirm={handleDelete}
      />
    </div>
  );

  if (embedded) return content;

  return (
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar
        title={t('mcp.custom')}
        onBack={() => navigate(-1)}
        actions={
          <Button type="button" size="sm" onClick={openCreate}>
            <Plus className="size-3.5" />
            {t('mcp.add')}
          </Button>
        }
      />
      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto w-full max-w-2xl">{content}</div>
      </div>
    </div>
  );
}
