import {
  ApiError,
  formatAssistantLiveStatus,
  formatMessagePreview,
  formatRelativeTime,
  type Assistant,
  type MessageSearchHit,
} from '@yuki/core';
import {
  Clock,
  Info,
  MoreHorizontal,
  Pencil,
  Pin,
  PinOff,
  Plus,
  Search,
  Trash2,
  X,
} from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { ConfirmDialog } from '@/components/common/confirm-dialog.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu.tsx';
import { Skeleton } from '@/components/ui/skeleton.tsx';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip.tsx';
import { useSplitShell } from '@/layouts/shell-utils.ts';
import { cn } from '@/lib/cn.ts';
import {
  useChatActions,
  useChatAssistants,
  useChatDrafts,
  useChatTimeline,
} from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export function ChatsListPane() {
  const { t, locale } = useAppTranslation();
  const navigate = useNavigate();
  const location = useLocation();
  const shell = useSplitShell();

  const { assistants, bootstrapping, wsState } = useChatAssistants();
  const { activeRuns } = useChatTimeline();
  const { draftsByAssistant } = useChatDrafts();
  const { searchMessages, upsertAssistantLocal, removeAssistantLocal } = useChatActions();

  const [query, setQuery] = useState('');
  const [messageHits, setMessageHits] = useState<MessageSearchHit[]>([]);
  const [deleteTarget, setDeleteTarget] = useState<Assistant | null>(null);
  const [deleting, setDeleting] = useState(false);

  const selectedChatId = location.pathname.startsWith('/chat/')
    ? location.pathname.slice('/chat/'.length).split('/')[0]
    : location.pathname.startsWith('/assistant/') && location.pathname !== '/assistant/new'
      ? location.pathname.slice('/assistant/'.length).split('/')[0]
      : null;

  const trimmedQuery = query.trim();

  useEffect(() => {
    if (!trimmedQuery) return;
    let active = true;
    const timer = setTimeout(() => {
      searchMessages(trimmedQuery, undefined, 30)
        .then((hits) => {
          if (active) setMessageHits(hits);
        })
        .catch(() => {
          if (active) setMessageHits([]);
        });
    }, 180);
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [trimmedQuery, searchMessages]);

  const displayedHits = trimmedQuery ? messageHits : [];
  const assistantById = useMemo(
    () => new Map(assistants.map((a) => [a.id, a])),
    [assistants],
  );

  const visibleAssistants = useMemo(() => {
    const q = trimmedQuery.toLowerCase();
    return assistants
      .filter((a) => {
        if (a.archived) return false;
        if (!q) return true;
        const draftText = draftsByAssistant[a.id]?.text ?? '';
        return (
          a.name.toLowerCase().includes(q) ||
          a.bio.toLowerCase().includes(q) ||
          draftText.toLowerCase().includes(q) ||
          formatMessagePreview(a.lastMessage, t).toLowerCase().includes(q)
        );
      })
      .sort((a, b) => {
        if (a.pinned !== b.pinned) return a.pinned ? -1 : 1;
        const at = a.lastMessageAt ? Date.parse(a.lastMessageAt) : 0;
        const bt = b.lastMessageAt ? Date.parse(b.lastMessageAt) : 0;
        return bt - at;
      });
  }, [assistants, draftsByAssistant, trimmedQuery, t]);

  const handleTogglePin = async (assistant: Assistant) => {
    const nextPinned = !assistant.pinned;
    upsertAssistantLocal({ ...assistant, pinned: nextPinned });
    try {
      const updated = await yukiApi.updateAssistant(assistant.id, { pinned: nextPinned });
      upsertAssistantLocal(updated);
    } catch {
      upsertAssistantLocal(assistant);
    }
  };

  const handleConfirmDelete = async () => {
    if (!deleteTarget) return;
    setDeleting(true);
    try {
      await yukiApi.deleteAssistant(deleteTarget.id);
      removeAssistantLocal(deleteTarget.id);
      if (selectedChatId === deleteTarget.id) {
        navigate('/chats', { replace: true });
      }
      setDeleteTarget(null);
      toast.success(t('common.done'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.deleteFailed'));
    } finally {
      setDeleting(false);
    }
  };

  return (
    <div className="flex h-full flex-col overflow-hidden bg-(--bg-sidebar) select-none">
      {/* Header */}
      <header className="yuki-window-drag flex h-13 shrink-0 items-center justify-between gap-2 border-b border-(--separator)/60 px-3.5">
        <div className="flex min-w-0 items-center gap-2">
          <h1 className="m-0 truncate text-[15px] font-semibold tracking-[-0.015em] text-foreground">
            {t('tabs.messages')}
          </h1>
          {wsState === 'reconnecting' ? (
            <span className="shrink-0 rounded-full bg-(--status-warning-bg) px-1.5 py-0.5 text-[10.5px] font-medium text-(--status-warning-fg)">
              {t('chats.reconnecting')}
            </span>
          ) : null}
        </div>

        <Tooltip>
          <TooltipTrigger
            render={
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                aria-label={t('assistant.new')}
                onClick={() => navigate('/assistant/new')}
                className="text-muted-foreground hover:text-foreground"
              />
            }
          >
            <Plus className="size-4" strokeWidth={1.75} aria-hidden="true" />
          </TooltipTrigger>
          <TooltipContent>{t('assistant.new')}</TooltipContent>
        </Tooltip>
      </header>

      {/* Search Bar */}
      <div className="px-3 pt-2.5 pb-2">
        <div className="relative flex items-center">
          <Search
            className="pointer-events-none absolute left-2.5 size-3.5 text-muted-foreground"
            strokeWidth={1.75}
            aria-hidden="true"
          />
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder={t('chats.search')}
            aria-label={t('chats.search')}
            className="h-8 w-full rounded-[9px] border-0 bg-(--fill-2) pr-12 pl-8 text-[12.5px] text-foreground outline-none transition-shadow placeholder:text-(--placeholder) focus-visible:ring-2 focus-visible:ring-ring/40"
          />
          {query ? (
            <button
              type="button"
              onClick={() => setQuery('')}
              aria-label={t('common.close')}
              className="absolute right-2 flex size-4 items-center justify-center rounded-full border-0 bg-(--fill) text-muted-foreground hover:text-foreground"
            >
              <X className="size-2.5" strokeWidth={2.2} aria-hidden="true" />
            </button>
          ) : (
            <button
              type="button"
              onClick={() => shell?.openCommandPalette()}
              title="⌘K"
              className="absolute right-1.5 rounded-md border-0 bg-(--bg-cell)/80 px-1.5 py-0.5 font-mono text-[10px] text-muted-foreground hover:text-foreground"
            >
              ⌘K
            </button>
          )}
        </div>
      </div>

      {/* Assistant List */}
      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-2 pb-4">
        {bootstrapping && assistants.length === 0 ? (
          <div className="space-y-1.5 px-1 pt-1">
            <Skeleton className="h-13 w-full rounded-[10px]" />
            <Skeleton className="h-13 w-full rounded-[10px]" />
            <Skeleton className="h-13 w-full rounded-[10px]" />
          </div>
        ) : visibleAssistants.length === 0 ? (
          <div className="px-3 py-10 text-center">
            <p className="text-[12.5px] text-muted-foreground">
              {trimmedQuery ? t('chats.noMatches') : t('chats.empty')}
            </p>
            {!trimmedQuery ? (
              <Button
                type="button"
                variant="secondary"
                size="sm"
                onClick={() => navigate('/assistant/new')}
                className="mt-3"
              >
                <Plus className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
                {t('chats.createFirst')}
              </Button>
            ) : null}
          </div>
        ) : (
          <ul className="space-y-0.5" role="list">
            {visibleAssistants.map((a) => {
              const selected = selectedChatId === a.id;
              const run = activeRuns[a.id];
              const liveStatus = run ? formatAssistantLiveStatus(a.status, run.toolName, t) : '';
              const draftText = draftsByAssistant[a.id]?.text?.trim() ?? '';
              const preview = liveStatus
                ? liveStatus
                : draftText
                  ? `${t('chats.draftPrefix')}${draftText}`
                  : formatMessagePreview(a.lastMessage, t);
              const timeLabel = a.lastMessageAt
                ? formatRelativeTime(a.lastMessageAt, t, locale)
                : '';

              return (
                <li key={a.id} className="group relative">
                  <button
                    type="button"
                    onClick={() => navigate(`/chat/${a.id}`)}
                    className={cn(
                      'flex w-full items-center gap-2.5 rounded-[11px] border-0 px-2.5 py-2.5 text-left transition-colors',
                      selected
                        ? 'bg-(--bg-cell) text-foreground shadow-(--shadow-control)'
                        : 'bg-transparent text-foreground hover:bg-(--fill-2)',
                    )}
                  >
                    <div className="relative shrink-0">
                      <AvatarBadge name={a.name} seed={a.id} assetId={a.avatarAssetId} size={38} />
                      {run ? (
                        <span
                          className="yuki-live-dot absolute -right-0.5 -bottom-0.5 size-2.5 rounded-full bg-(--accent) ring-2 ring-(--bg-sidebar)"
                          aria-hidden="true"
                        />
                      ) : null}
                    </div>

                    <div className="min-w-0 flex-1">
                      <div className="flex items-center justify-between gap-1.5">
                        <span className="flex min-w-0 items-center gap-1 truncate text-[13.5px] font-medium text-foreground">
                          <span className="truncate">{a.name}</span>
                          {a.pinned ? (
                            <Pin
                              className="size-3 shrink-0 text-muted-foreground/75"
                              strokeWidth={1.75}
                              aria-hidden="true"
                            />
                          ) : null}
                        </span>
                        {timeLabel ? (
                          <span className="tabular-nums shrink-0 text-[11px] text-muted-foreground group-hover:opacity-0">
                            {timeLabel}
                          </span>
                        ) : null}
                      </div>

                      <div className="mt-0.5 flex items-center justify-between gap-2">
                        <span
                          className={cn(
                            'truncate text-[12px]',
                            liveStatus
                              ? 'font-medium text-(--accent-text)'
                              : draftText
                                ? 'text-(--status-danger-fg)'
                                : 'text-muted-foreground',
                          )}
                        >
                          {preview}
                        </span>
                        {a.unreadCount > 0 ? (
                          <span className="tabular-nums flex h-[17px] min-w-[17px] shrink-0 items-center justify-center rounded-full bg-primary px-1 text-[10.5px] font-semibold text-primary-foreground">
                            {a.unreadCount > 99 ? '99+' : a.unreadCount}
                          </span>
                        ) : null}
                      </div>
                    </div>
                  </button>

                  {/* Hover / touch context menu */}
                  <div className="yuki-hover-reveal absolute top-2 right-1.5">
                    <DropdownMenu>
                      <DropdownMenuTrigger
                        render={
                          <Button
                            type="button"
                            variant="ghost"
                            size="icon-xs"
                            aria-label={t('chat.moreActions')}
                            onClick={(e) => e.stopPropagation()}
                            className="bg-(--bg-sidebar)/90 text-muted-foreground hover:text-foreground"
                          />
                        }
                      >
                        <MoreHorizontal className="size-3.5" strokeWidth={1.75} />
                      </DropdownMenuTrigger>
                      <DropdownMenuContent align="end" sideOffset={4}>
                        <DropdownMenuItem onClick={() => void handleTogglePin(a)}>
                          {a.pinned ? (
                            <PinOff className="size-3.5" strokeWidth={1.75} />
                          ) : (
                            <Pin className="size-3.5" strokeWidth={1.75} />
                          )}
                          {a.pinned ? t('chats.unpin') : t('chats.pin')}
                        </DropdownMenuItem>
                        <DropdownMenuItem onClick={() => navigate(`/assistant/${a.id}/schedules`)}>
                          <Clock className="size-3.5" strokeWidth={1.75} />
                          {t('schedule.title')}
                        </DropdownMenuItem>
                        <DropdownMenuItem onClick={() => navigate(`/assistant/${a.id}`)}>
                          <Info className="size-3.5" strokeWidth={1.75} />
                          {t('assistant.details')}
                        </DropdownMenuItem>
                        <DropdownMenuItem onClick={() => navigate(`/assistant/${a.id}/edit`)}>
                          <Pencil className="size-3.5" strokeWidth={1.75} />
                          {t('assistant.edit')}
                        </DropdownMenuItem>
                        <DropdownMenuSeparator />
                        <DropdownMenuItem
                          variant="destructive"
                          onClick={() => setDeleteTarget(a)}
                        >
                          <Trash2 className="size-3.5" strokeWidth={1.75} />
                          {t('common.delete')}
                        </DropdownMenuItem>
                      </DropdownMenuContent>
                    </DropdownMenu>
                  </div>
                </li>
              );
            })}
          </ul>
        )}

        {/* Message Search Hits */}
        {displayedHits.length > 0 ? (
          <div className="mt-4">
            <div className="mb-1 px-2 text-[11px] font-semibold tracking-wider text-muted-foreground/80 uppercase">
              {t('chats.searchHistoryTitle', { count: displayedHits.length })}
            </div>
            <ul className="space-y-0.5" role="list">
              {displayedHits.map((hit) => {
                const targetAssistant = assistantById.get(hit.assistantId);
                return (
                  <li key={`${hit.assistantId}:${hit.seq}`}>
                    <button
                      type="button"
                      onClick={() => navigate(`/chat/${hit.assistantId}?jumpSeq=${hit.seq}`)}
                      className="flex w-full flex-col gap-0.5 rounded-[9px] border-0 bg-transparent px-2.5 py-2 text-left transition-colors hover:bg-(--fill-2)"
                    >
                      <span className="truncate text-[12px] font-medium text-foreground">
                        {targetAssistant?.name ?? hit.assistantId}
                      </span>
                      <span className="line-clamp-2 text-[11.5px] text-muted-foreground">
                        {hit.snippet}
                      </span>
                    </button>
                  </li>
                );
              })}
            </ul>
          </div>
        ) : null}
      </div>

      <ConfirmDialog
        open={deleteTarget !== null}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null);
        }}
        title={
          deleteTarget
            ? t('common.deleteNamed', { name: deleteTarget.name })
            : t('assistant.delete')
        }
        description={t('assistant.deleteMessage')}
        confirmLabel={t('common.delete')}
        cancelLabel={t('common.cancel')}
        loading={deleting}
        onConfirm={handleConfirmDelete}
      />
    </div>
  );
}
