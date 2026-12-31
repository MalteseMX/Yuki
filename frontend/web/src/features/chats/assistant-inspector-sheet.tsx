import { ApiError, type Assistant, type McpServer } from '@yuki/core';
import {
  Brain,
  CalendarClock,
  ChevronRight,
  Globe,
  Pencil,
  Pin,
  Plug,
  Trash2,
  Webhook,
} from 'lucide-react';
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet.tsx';
import { Switch } from '@/components/ui/switch.tsx';
import { useChatActions } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

interface AssistantInspectorSheetProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  assistantId: string;
  assistant: Assistant | null;
  onOpenBrowser: (assistantId: string) => void;
}

export function AssistantInspectorSheet({
  open,
  onOpenChange,
  assistantId,
  assistant,
  onOpenBrowser,
}: AssistantInspectorSheetProps) {
  const { t } = useAppTranslation();
  const navigate = useNavigate();
  const { upsertAssistantLocal, removeAssistantLocal } = useChatActions();

  const [mcpServers, setMcpServers] = useState<McpServer[]>([]);
  const [savingMcpId, setSavingMcpId] = useState<string | null>(null);
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [deleting, setDeleting] = useState(false);

  useEffect(() => {
    if (!open) return;
    let active = true;
    yukiApi
      .listMcpServers()
      .then((res) => {
        if (active) setMcpServers((res.items ?? []).filter((s) => s.enabled));
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, [open]);

  const handleTogglePin = async (next: boolean) => {
    if (!assistant) return;
    upsertAssistantLocal({ ...assistant, pinned: next });
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, { pinned: next });
      upsertAssistantLocal(updated);
    } catch (err) {
      upsertAssistantLocal(assistant);
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    }
  };

  const handleToggleWebSearch = async (next: boolean) => {
    if (!assistant) return;
    const optimistic: Assistant = {
      ...assistant,
      toolConfig: { ...assistant.toolConfig, tavilyEnabled: next },
    };
    upsertAssistantLocal(optimistic);
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, {
        toolConfig: { ...assistant.toolConfig, tavilyEnabled: next },
      });
      upsertAssistantLocal(updated);
    } catch (err) {
      upsertAssistantLocal(assistant);
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    }
  };

  const handleToggleMcp = async (serverId: string) => {
    if (!assistant || savingMcpId) return;
    const current = assistant.toolConfig?.mcpIds ?? [];
    const nextIds = current.includes(serverId)
      ? current.filter((x) => x !== serverId)
      : [...current, serverId];
    setSavingMcpId(serverId);
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, {
        toolConfig: { ...assistant.toolConfig, mcpIds: nextIds },
      });
      upsertAssistantLocal(updated);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.saveFailed'));
    } finally {
      setSavingMcpId(null);
    }
  };

  const handleConfirmDelete = async () => {
    if (!assistant) return;
    setDeleting(true);
    try {
      await yukiApi.deleteAssistant(assistant.id);
      removeAssistantLocal(assistant.id);
      setDeleteOpen(false);
      onOpenChange(false);
      navigate('/chats', { replace: true });
      toast.success(t('common.done'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.deleteFailed'));
    } finally {
      setDeleting(false);
    }
  };

  const boundMcpIds = assistant?.toolConfig?.mcpIds ?? [];
  const webSearchEnabled = assistant?.toolConfig?.tavilyEnabled ?? true;

  return (
    <>
      <Sheet open={open} onOpenChange={onOpenChange}>
        <SheetContent className="flex flex-col sm:max-w-[380px]">
          <SheetHeader>
            <div className="flex items-center gap-3 pr-6">
              <AvatarBadge
                name={assistant?.name ?? t('chat.assistant')}
                seed={assistantId}
                assetId={assistant?.avatarAssetId}
                size={44}
              />
              <div className="min-w-0 flex-1">
                <SheetTitle className="truncate">
                  {assistant?.name ?? t('chat.assistant')}
                </SheetTitle>
                {assistant?.bio ? (
                  <SheetDescription className="line-clamp-2 text-[12px]">
                    {assistant.bio}
                  </SheetDescription>
                ) : null}
              </div>
              <Button
                type="button"
                variant="secondary"
                size="icon-sm"
                aria-label={t('assistant.edit')}
                onClick={() => {
                  onOpenChange(false);
                  navigate(`/assistant/${assistantId}/edit`);
                }}
              >
                <Pencil className="size-3.5" strokeWidth={1.75} />
              </Button>
            </div>
          </SheetHeader>

          <div className="yuki-scroll flex-1 space-y-5 overflow-y-auto px-6 py-4">
            {/* Quick toggles */}
            {assistant ? (
              <div className="divide-y divide-(--separator)/70 overflow-hidden rounded-[12px] bg-(--bg-2)">
                <div className="flex items-center justify-between gap-3 px-3.5 py-2.5">
                  <div className="flex items-center gap-2.5 text-[13.5px] font-medium text-foreground">
                    <Pin className="size-4 text-muted-foreground" strokeWidth={1.75} />
                    <span>{t('chats.pin')}</span>
                  </div>
                  <Switch
                    checked={assistant.pinned}
                    onCheckedChange={(checked) => void handleTogglePin(checked)}
                    aria-label={t('chats.pin')}
                  />
                </div>

                <div className="flex items-center justify-between gap-3 px-3.5 py-2.5">
                  <div className="flex items-center gap-2.5 text-[13.5px] font-medium text-foreground">
                    <Globe className="size-4 text-muted-foreground" strokeWidth={1.75} />
                    <span>{t('assistant.webSearch')}</span>
                  </div>
                  <Switch
                    checked={webSearchEnabled}
                    onCheckedChange={(checked) => void handleToggleWebSearch(checked)}
                    aria-label={t('assistant.webSearch')}
                  />
                </div>
              </div>
            ) : null}

            {/* Capabilities & sub-pages */}
            <div className="space-y-1">
              <p className="mb-2 text-[11.5px] font-semibold tracking-wider text-muted-foreground uppercase">
                {t('assistant.details')}
              </p>
              {(
                [
                  {
                    icon: Brain,
                    label: t('assistant.memory'),
                    onClick: () => {
                      onOpenChange(false);
                      navigate(`/assistant/${assistantId}/memory`);
                    },
                  },
                  {
                    icon: CalendarClock,
                    label: t('tabs.schedules'),
                    onClick: () => {
                      onOpenChange(false);
                      navigate(`/assistant/${assistantId}/schedules`);
                    },
                  },
                  {
                    icon: Webhook,
                    label: t('webhook.title'),
                    onClick: () => {
                      onOpenChange(false);
                      navigate(`/assistant/${assistantId}/webhooks`);
                    },
                  },
                  {
                    icon: Globe,
                    label: t('assistant.browser'),
                    onClick: () => {
                      onOpenChange(false);
                      onOpenBrowser(assistantId);
                    },
                  },
                ] as const
              ).map((entry) => {
                const Icon = entry.icon;
                return (
                  <button
                    key={entry.label}
                    type="button"
                    onClick={entry.onClick}
                    className="flex w-full items-center gap-3 rounded-[10px] border-0 bg-(--bg-2) px-3.5 py-2.5 text-left text-[13.5px] font-medium text-foreground transition-colors hover:bg-(--fill)"
                  >
                    <Icon className="size-4 shrink-0 text-muted-foreground" strokeWidth={1.75} />
                    <span className="flex-1">{entry.label}</span>
                    <ChevronRight className="size-4 text-muted-foreground/70" strokeWidth={1.75} />
                  </button>
                );
              })}
            </div>

            {/* Inline MCP toggles */}
            {assistant ? (
              <div className="space-y-1.5">
                <div className="flex items-center justify-between">
                  <p className="text-[11.5px] font-semibold tracking-wider text-muted-foreground uppercase">
                    {t('profile.customMcp')}
                  </p>
                  <button
                    type="button"
                    onClick={() => {
                      onOpenChange(false);
                      navigate('/mcp');
                    }}
                    className="border-0 bg-transparent p-0 text-[11.5px] font-medium text-(--accent-text) hover:underline"
                  >
                    {t('mcp.extensions')}
                  </button>
                </div>
                {mcpServers.length > 0 ? (
                  <div className="divide-y divide-(--separator)/70 overflow-hidden rounded-[12px] bg-(--bg-2)">
                    {mcpServers.map((srv) => {
                      const checked = boundMcpIds.includes(srv.id);
                      return (
                        <div
                          key={srv.id}
                          className="flex items-center justify-between gap-3 px-3.5 py-2.5"
                        >
                          <div className="flex min-w-0 items-center gap-2.5">
                            <Plug
                              className="size-4 shrink-0 text-muted-foreground"
                              strokeWidth={1.75}
                            />
                            <span className="truncate text-[13px] font-medium text-foreground">
                              {srv.name}
                            </span>
                          </div>
                          <Switch
                            checked={checked}
                            disabled={savingMcpId === srv.id}
                            onCheckedChange={() => void handleToggleMcp(srv.id)}
                            aria-label={srv.name}
                          />
                        </div>
                      );
                    })}
                  </div>
                ) : (
                  <button
                    type="button"
                    onClick={() => {
                      onOpenChange(false);
                      navigate('/mcp');
                    }}
                    className="flex w-full items-center gap-2.5 rounded-[10px] border-0 bg-(--bg-2) px-3.5 py-2.5 text-left text-[12.5px] text-muted-foreground transition-colors hover:bg-(--fill) hover:text-foreground"
                  >
                    <Plug className="size-4 shrink-0" strokeWidth={1.75} />
                    <span className="flex-1">{t('mcp.empty')}</span>
                    <ChevronRight className="size-4 opacity-60" strokeWidth={1.75} />
                  </button>
                )}
              </div>
            ) : null}

            {/* Danger action */}
            {assistant ? (
              <div className="pt-2">
                <Button
                  type="button"
                  variant="ghost"
                  className="w-full justify-center text-(--status-danger-fg) hover:bg-(--status-danger-bg) hover:text-(--status-danger-fg)"
                  onClick={() => setDeleteOpen(true)}
                >
                  <Trash2 className="size-4" strokeWidth={1.75} />
                  {t('common.delete')}
                </Button>
              </div>
            ) : null}
          </div>
        </SheetContent>
      </Sheet>

      <ConfirmDialog
        open={deleteOpen}
        onOpenChange={setDeleteOpen}
        title={
          assistant
            ? t('common.deleteNamed', { name: assistant.name })
            : t('assistant.delete')
        }
        description={t('assistant.deleteMessage')}
        confirmLabel={t('common.delete')}
        cancelLabel={t('common.cancel')}
        destructive
        loading={deleting}
        onConfirm={() => void handleConfirmDelete()}
      />
    </>
  );
}
