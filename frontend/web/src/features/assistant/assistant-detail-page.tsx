import { ApiError, type McpServer } from '@yuki/core';
import {
  Brain,
  Check,
  ChevronRight,
  Clock,
  Globe,
  Link2,
  Loader2,
  MessageSquare,
  Monitor,
  Pencil,
  Pin,
  PinOff,
  Plug,
  Trash2,
} from 'lucide-react';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { EmptyState } from '@/components/common/empty-state.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Badge } from '@/components/ui/badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent } from '@/components/ui/card.tsx';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog.tsx';
import { Switch } from '@/components/ui/switch.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { cn } from '@/lib/cn.ts';
import { useChatActions, useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export function AssistantDetailPage() {
  const { t } = useAppTranslation();
  const { id: assistantId } = useParams<{ id: string }>();
  const navigate = useNavigate();
  const { assistants } = useChatAssistants();
  const { upsertAssistantLocal, removeAssistantLocal } = useChatActions();

  const [scheduleCount, setScheduleCount] = useState(0);
  const [webhookCount, setWebhookCount] = useState(0);
  const [mcpServers, setMcpServers] = useState<McpServer[]>([]);
  const [mcpDialogOpen, setMcpDialogOpen] = useState(false);
  const [savingMcp, setSavingMcp] = useState(false);
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [loadFailed, setLoadFailed] = useState(false);
  const [reloadTick, setReloadTick] = useState(0);

  const assistant = assistants.find((a) => a.id === assistantId);

  useEffect(() => {
    if (!assistantId) return;
    let active = true;
    void reloadTick;

    Promise.all([
      yukiApi.getAssistant(assistantId).catch(() => null),
      yukiApi.listSchedules(assistantId).catch(() => ({ items: [] })),
      yukiApi.listWebhooks(assistantId).catch(() => ({ items: [] })),
      yukiApi.listMcpServers().catch(() => ({ items: [] })),
    ]).then(([asst, schedRes, webhookRes, mcpRes]) => {
      if (!active) return;
      if (asst) {
        setLoadFailed(false);
        upsertAssistantLocal(asst);
      } else {
        setLoadFailed(true);
      }
      setScheduleCount((schedRes.items ?? []).filter((s) => s.enabled).length);
      setWebhookCount(
        (webhookRes.items ?? []).filter((w) => w.enabled && !w.disabledByAdmin).length,
      );
      setMcpServers(mcpRes.items ?? []);
    });

    return () => {
      active = false;
    };
  }, [assistantId, reloadTick, upsertAssistantLocal]);

  const handleTogglePin = async () => {
    if (!assistant) return;
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, { pinned: !assistant.pinned });
      upsertAssistantLocal(updated);
    } catch {
      // ignore
    }
  };

  const handleToggleWebSearch = async (next: boolean) => {
    if (!assistant) return;
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, {
        toolConfig: { ...assistant.toolConfig, tavilyEnabled: next },
      });
      upsertAssistantLocal(updated);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    }
  };

  const handleToggleMcpBinding = async (serverId: string) => {
    if (!assistant || savingMcp) return;
    const current = assistant.toolConfig?.mcpIds ?? [];
    const nextIds = current.includes(serverId)
      ? current.filter((x) => x !== serverId)
      : [...current, serverId];
    setSavingMcp(true);
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, {
        toolConfig: { ...assistant.toolConfig, mcpIds: nextIds },
      });
      upsertAssistantLocal(updated);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setSavingMcp(false);
    }
  };

  const handleDelete = async () => {
    if (!assistant) return;
    setDeleting(true);
    try {
      await yukiApi.deleteAssistant(assistant.id);
      removeAssistantLocal(assistant.id);
      setDeleteOpen(false);
      navigate('/chats', { replace: true });
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.deleteFailed'));
    } finally {
      setDeleting(false);
    }
  };

  const boundMcpIds = assistant?.toolConfig?.mcpIds ?? [];
  const enabledMcpServers = mcpServers.filter((s) => s.enabled);

  return (
    <div className="flex h-full flex-col bg-(--bg-grouped)">
      <WorkspaceTopBar
        title={t('assistant.details')}
        onBack={() => navigate(-1)}
        actions={
          assistant ? (
            <Button
              type="button"
              size="sm"
              variant="secondary"
              onClick={() => navigate(`/assistant/${assistant.id}/edit`)}
            >
              <Pencil className="size-3.5" />
              {t('assistant.edit')}
            </Button>
          ) : null
        }
      />

      {!assistant ? (
        <div className="flex flex-1 items-center justify-center">
          {loadFailed ? (
            <EmptyState
              icon={<MessageSquare className="size-5" />}
              title={t('assistant.loadFailed')}
              action={
                <Button
                  type="button"
                  onClick={() => {
                    setLoadFailed(false);
                    setReloadTick((n) => n + 1);
                  }}
                >
                  {t('error.reload')}
                </Button>
              }
            />
          ) : (
            <Loader2 className="size-6 animate-spin text-(--accent)" />
          )}
        </div>
      ) : (
        <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-6 py-6">
          <div className="mx-auto flex w-full max-w-2xl flex-col gap-5">
            {/* Hero Profile Card */}
            <Card>
              <CardContent className="flex flex-col gap-5 sm:flex-row sm:items-center sm:justify-between">
                <div className="flex min-w-0 items-center gap-4">
                  <AvatarBadge
                    name={assistant.name}
                    seed={assistant.id}
                    assetId={assistant.avatarAssetId}
                    size={64}
                  />
                  <div className="min-w-0 space-y-1">
                    <div className="flex items-center gap-2">
                      <h1 className="truncate text-[18px] font-bold tracking-[-0.02em] text-foreground">
                        {assistant.name}
                      </h1>
                      {assistant.pinned ? (
                        <Badge variant="secondary">{t('chats.pinned')}</Badge>
                      ) : null}
                    </div>
                    {assistant.bio ? (
                      <p className="line-clamp-2 text-[13px] leading-relaxed text-muted-foreground">
                        {assistant.bio}
                      </p>
                    ) : null}
                  </div>
                </div>

                <div className="flex shrink-0 flex-wrap items-center gap-2">
                  <Button type="button" size="sm" onClick={() => navigate(`/chat/${assistant.id}`)}>
                    <MessageSquare className="size-3.5" />
                    {t('assistant.send')}
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    onClick={() => void handleTogglePin()}
                  >
                    {assistant.pinned ? (
                      <>
                        <PinOff className="size-3.5" />
                        {t('chats.unpin')}
                      </>
                    ) : (
                      <>
                        <Pin className="size-3.5" />
                        {t('chats.pin')}
                      </>
                    )}
                  </Button>
                </div>
              </CardContent>
            </Card>

            {/* Capabilities Grid */}
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <button
                type="button"
                onClick={() => navigate(`/assistant/${assistant.id}/schedules`)}
                className="flex items-center justify-between gap-3 rounded-2xl bg-(--bg-cell) p-4 text-left transition-colors hover:bg-(--fill-1)"
              >
                <div className="flex items-center gap-3">
                  <span className="flex size-10 shrink-0 items-center justify-center rounded-xl bg-(--status-warning-bg) text-(--status-warning-fg)">
                    <Clock className="size-4.5" />
                  </span>
                  <div>
                    <p className="text-[13.5px] font-semibold text-foreground">
                      {t('schedule.title')}
                    </p>
                    <p className="tabular-nums text-[12px] text-muted-foreground">
                      {scheduleCount} {t('schedule.active')}
                    </p>
                  </div>
                </div>
                <ChevronRight className="size-4 text-(--label-3)" />
              </button>

              <button
                type="button"
                onClick={() => setMcpDialogOpen(true)}
                className="flex items-center justify-between gap-3 rounded-2xl bg-(--bg-cell) p-4 text-left transition-colors hover:bg-(--fill-1)"
              >
                <div className="flex items-center gap-3">
                  <span className="flex size-10 shrink-0 items-center justify-center rounded-xl bg-(--purple-soft) text-(--purple)">
                    <Plug className="size-4.5" />
                  </span>
                  <div>
                    <p className="text-[13.5px] font-semibold text-foreground">
                      {t('mcp.extensions')}
                    </p>
                    <p className="tabular-nums text-[12px] text-muted-foreground">
                      {boundMcpIds.length}
                    </p>
                  </div>
                </div>
                <ChevronRight className="size-4 text-(--label-3)" />
              </button>

              <div className="flex items-center justify-between gap-3 rounded-2xl bg-(--bg-cell) p-4">
                <div className="flex items-center gap-3">
                  <span className="flex size-10 shrink-0 items-center justify-center rounded-xl bg-(--accent-soft) text-(--accent)">
                    <Globe className="size-4.5" />
                  </span>
                  <p className="text-[13.5px] font-semibold text-foreground">
                    {t('assistant.webSearch')}
                  </p>
                </div>
                <Switch
                  checked={Boolean(assistant.toolConfig?.tavilyEnabled)}
                  onCheckedChange={(val) => void handleToggleWebSearch(val)}
                  aria-label={t('assistant.webSearch')}
                />
              </div>

              <button
                type="button"
                onClick={() => navigate(`/assistant/${assistant.id}/memory`)}
                className="flex items-center justify-between gap-3 rounded-2xl bg-(--bg-cell) p-4 text-left transition-colors hover:bg-(--fill-1)"
              >
                <div className="flex items-center gap-3">
                  <span className="flex size-10 shrink-0 items-center justify-center rounded-xl bg-(--status-success-bg) text-(--status-success-fg)">
                    <Brain className="size-4.5" />
                  </span>
                  <p className="text-[13.5px] font-semibold text-foreground">
                    {t('assistant.memory')}
                  </p>
                </div>
                <ChevronRight className="size-4 text-(--label-3)" />
              </button>

              <button
                type="button"
                onClick={() => navigate(`/assistant/${assistant.id}/webhooks`)}
                className="flex items-center justify-between gap-3 rounded-2xl bg-(--bg-cell) p-4 text-left transition-colors hover:bg-(--fill-1)"
              >
                <div className="flex items-center gap-3">
                  <span className="flex size-10 shrink-0 items-center justify-center rounded-xl bg-(--accent-soft) text-(--accent)">
                    <Link2 className="size-4.5" />
                  </span>
                  <div>
                    <p className="text-[13.5px] font-semibold text-foreground">
                      {t('webhook.title')}
                    </p>
                    <p className="tabular-nums text-[12px] text-muted-foreground">
                      {webhookCount}
                    </p>
                  </div>
                </div>
                <ChevronRight className="size-4 text-(--label-3)" />
              </button>

              <button
                type="button"
                onClick={() => navigate(`/assistant/${assistant.id}/browser`)}
                className="flex items-center justify-between gap-3 rounded-2xl bg-(--bg-cell) p-4 text-left transition-colors hover:bg-(--fill-1)"
              >
                <div className="flex items-center gap-3">
                  <span className="flex size-10 shrink-0 items-center justify-center rounded-xl bg-(--accent-soft) text-(--accent)">
                    <Monitor className="size-4.5" />
                  </span>
                  <p className="text-[13.5px] font-semibold text-foreground">
                    {t('assistant.browser')}
                  </p>
                </div>
                <ChevronRight className="size-4 text-(--label-3)" />
              </button>
            </div>

            {/* Danger Zone */}
            <Card>
              <CardContent className="flex items-center justify-between gap-4 py-4">
                <div className="min-w-0">
                  <p className="text-[13.5px] font-medium text-foreground">
                    {t('assistant.delete')}
                  </p>
                  <p className="text-[12px] text-muted-foreground">
                    {t('assistant.deleteMessage')}
                  </p>
                </div>
                <Button
                  type="button"
                  variant="destructive"
                  size="sm"
                  onClick={() => setDeleteOpen(true)}
                >
                  <Trash2 className="size-3.5" />
                  {t('common.delete')}
                </Button>
              </CardContent>
            </Card>
          </div>
        </div>
      )}

      {/* MCP Extensions Dialog */}
      <Dialog open={mcpDialogOpen} onOpenChange={setMcpDialogOpen}>
        <DialogContent className="max-w-md">
          <DialogHeader>
            <DialogTitle>{t('mcp.extensions')}</DialogTitle>
            <DialogDescription>{t('mcp.enable')}</DialogDescription>
          </DialogHeader>

          {enabledMcpServers.length === 0 ? (
            <div className="py-6 text-center">
              <p className="text-[13px] text-muted-foreground">{t('mcp.noneAvailable')}</p>
              <Button
                type="button"
                className="mt-4"
                onClick={() => {
                  setMcpDialogOpen(false);
                  navigate('/mcp');
                }}
              >
                {t('mcp.goAdd')}
              </Button>
            </div>
          ) : (
            <div className="divide-y divide-(--border-subtle) rounded-xl bg-(--bg-grouped)">
              {enabledMcpServers.map((srv) => {
                const active = boundMcpIds.includes(srv.id);
                return (
                  <button
                    key={srv.id}
                    type="button"
                    disabled={savingMcp}
                    onClick={() => void handleToggleMcpBinding(srv.id)}
                    className="flex h-11 w-full items-center gap-3 border-0 bg-transparent px-3.5 text-left transition-colors hover:bg-(--fill-1) disabled:opacity-60"
                  >
                    <Plug
                      className={cn(
                        'size-4 shrink-0',
                        active ? 'text-(--accent)' : 'text-muted-foreground',
                      )}
                    />
                    <span className="min-w-0 flex-1 truncate text-[13px] font-medium text-foreground">
                      {srv.name}
                    </span>
                    {active ? <Check className="size-4 shrink-0 text-(--accent)" /> : null}
                  </button>
                );
              })}
            </div>
          )}

          <DialogFooter>
            <Button
              type="button"
              variant="ghost"
              onClick={() => {
                setMcpDialogOpen(false);
                navigate('/mcp');
              }}
            >
              {t('mcp.manageAll')}
            </Button>
            <Button type="button" onClick={() => setMcpDialogOpen(false)}>
              {t('common.done')}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <ConfirmDialog
        open={deleteOpen}
        onOpenChange={setDeleteOpen}
        title={
          assistant ? t('common.deleteNamed', { name: assistant.name }) : t('assistant.delete')
        }
        description={t('assistant.deleteMessage')}
        confirmLabel={t('common.delete')}
        cancelLabel={t('common.cancel')}
        loading={deleting}
        onConfirm={handleDelete}
      />
    </div>
  );
}
