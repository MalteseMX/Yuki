import {
  ApiError,
  formatAssistantLiveStatus,
  formatMessagePreview,
  formatRelativeTime,
  Radii,
  type Assistant,
  type MessageSearchHit,
} from '@yuki/core';
import { useEffect, useMemo, useState } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { GlassConfirmModal, GlassModal } from '@/components/glass/glass-modal.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { cn } from '@/lib/cn.ts';
import {
  useChatActions,
  useChatAssistants,
  useChatDrafts,
  useChatTimeline,
} from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

/**
 * Unified Chats list pane (identical visual language across wide middle column & narrow mobile screen):
 * 56px translucent header + search bar + grouped 24px BentoCard chat rows.
 */
export function ChatsListPane() {
  const { t, locale } = useAppTranslation();
  const navigate = useNavigate();
  const location = useLocation();
  const { assistants, bootstrapping, wsState } = useChatAssistants();
  const { activeRuns } = useChatTimeline();
  const { draftsByAssistant } = useChatDrafts();
  const { searchMessages, upsertAssistantLocal, removeAssistantLocal } = useChatActions();

  const [query, setQuery] = useState('');
  const [messageHits, setMessageHits] = useState<MessageSearchHit[]>([]);
  const [menuTarget, setMenuTarget] = useState<Assistant | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<Assistant | null>(null);
  const [deleting, setDeleting] = useState(false);

  const selectedChatId = location.pathname.startsWith('/chat/')
    ? location.pathname.slice('/chat/'.length).split('/')[0]
    : null;

  const trimmedQuery = query.trim();

  useEffect(() => {
    if (!trimmedQuery) return;
    let active = true;
    const timer = setTimeout(() => {
      searchMessages(trimmedQuery, undefined, 40)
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

  const displayedMessageHits = trimmedQuery ? messageHits : [];
  const assistantById = useMemo(
    () => new Map(assistants.map((a) => [a.id, a])),
    [assistants],
  );

  const visibleList = useMemo(() => {
    const q = query.trim().toLowerCase();
    return assistants.filter((a) => {
      if (a.archived) return false;
      if (!q) return true;
      const draftText = draftsByAssistant[a.id]?.text ?? '';
      return (
        a.name.toLowerCase().includes(q) ||
        a.bio.toLowerCase().includes(q) ||
        draftText.toLowerCase().includes(q) ||
        formatMessagePreview(a.lastMessage, t).toLowerCase().includes(q)
      );
    });
  }, [assistants, draftsByAssistant, query, t]);

  const pinnedList = useMemo(() => visibleList.filter((a) => a.pinned), [visibleList]);

  const handleTogglePin = async (assistant: Assistant) => {
    setMenuTarget(null);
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
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.deleteFailed'));
    } finally {
      setDeleting(false);
    }
  };

  const showPinnedStrip = pinnedList.length > 0 && visibleList.length > 3;

  return (
    <div className="flex h-full flex-col overflow-hidden">
      {/* Unified 48px Header Bar (identical on wide middle column & narrow screen) */}
      <header
        className="yuki-sidebar-topbar flex shrink-0 items-center justify-between gap-2 px-3"
        style={{
          paddingTop: 'env(safe-area-inset-top, 0px)',
          minHeight: 'calc(48px + env(safe-area-inset-top, 0px))',
        }}
      >
        <div className="flex h-[48px] min-w-0 items-center gap-2">
          <h1 className="m-0 truncate text-[15px] font-bold tracking-[-0.2px] text-[var(--text-primary)]">
            {t('tabs.messages')}
          </h1>
          {wsState === 'reconnecting' ? (
            <span
              className="shrink-0 rounded-full px-2 py-0.5 text-[11px] font-semibold"
              style={{
                backgroundColor: 'var(--warning-soft)',
                color: 'var(--warning)',
              }}
            >
              {t('chats.reconnecting')}
            </span>
          ) : null}
        </div>

        <button
          type="button"
          onClick={() => navigate('/assistant/new')}
          aria-label={t('assistant.new')}
          className="yuki-pressable yuki-touch-target flex size-[32px] shrink-0 items-center justify-center rounded-[8px] border-0 bg-transparent transition-colors hover:bg-[var(--fill-subtle)]"
        >
          <AppIcon name="plus" size={18} color="var(--accent)" />
        </button>
      </header>

      <div className="yuki-scroll min-h-0 flex-1 overflow-y-auto px-3 pt-2.5 pb-5">
        <div className="mb-2.5 flex flex-col gap-2">
          {/* Search box */}
          <div className="yuki-input-shell yuki-field-ring flex h-[34px] items-center gap-2 rounded-[9px] bg-[var(--fill-subtle)] px-2.5">
            <AppIcon name="search" size={14} color="var(--text-tertiary)" />
            <input
              type="search"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={t('chats.search')}
              aria-label={t('chats.search')}
              className="h-full min-w-0 flex-1 border-0 bg-transparent text-[13px] text-[var(--text-primary)] placeholder:text-[var(--text-tertiary)] focus:outline-none"
            />
            {query ? (
              <button
                type="button"
                onClick={() => setQuery('')}
                aria-label={t('common.close')}
                className="yuki-pressable flex size-5 items-center justify-center rounded-full border-0 bg-transparent"
              >
                <AppIcon name="close" size={14} color="var(--text-tertiary)" />
              </button>
            ) : null}
          </div>

          {/* Horizontal Pinned Assistants Strip (shown only when list is long enough to avoid duplicating 1-2 rows) */}
          {showPinnedStrip ? (
          <div className="yuki-snap-x flex gap-3.5 overflow-x-auto px-0.5 py-1">
            {pinnedList.map((item) => {
              const busy = Boolean(
                formatAssistantLiveStatus(item.status, activeRuns[item.id]?.toolName, t),
              );
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => navigate(`/chat/${item.id}`)}
                  onContextMenu={(e) => {
                    e.preventDefault();
                    setMenuTarget(item);
                  }}
                  className="yuki-pressable flex w-[64px] shrink-0 flex-col items-center gap-1.5 border-0 bg-transparent p-0"
                >
                  <div className="relative">
                    <AvatarBadge
                      name={item.name}
                      seed={item.id}
                      assetId={item.avatarAssetId}
                      size={52}
                      online={busy}
                      dotColor="var(--accent)"
                    />
                    {item.unreadCount > 0 ? (
                      <span
                        className="tabular-nums absolute -top-[3px] -right-1 flex h-[18px] min-w-[18px] items-center justify-center rounded-full px-1 text-[10px] font-bold text-white"
                        style={{ backgroundColor: 'var(--danger-fill)' }}
                      >
                        {item.unreadCount > 9 ? '9+' : item.unreadCount}
                      </span>
                    ) : null}
                  </div>
                  <span className="w-full truncate text-center text-[11.5px] font-medium text-[var(--text-primary)]">
                    {item.name}
                  </span>
                </button>
              );
            })}
          </div>
        ) : null}
      </div>

      {/* Main Grouped Chat List Card (Radii.card = 24px, borderless) */}
      {visibleList.length > 0 ? (
        <div className="overflow-hidden bg-[var(--card-surface)]" style={{ borderRadius: Radii.card }}>
          {visibleList.map((item) => {
            const liveText = formatAssistantLiveStatus(
              item.status,
              activeRuns[item.id]?.toolName,
              t,
            );
            const draft = draftsByAssistant[item.id];
            const hasDraft = Boolean(
              draft && (draft.text.trim().length > 0 || draft.attachments.length > 0),
            );
            const draftSummary = draft
              ? draft.text.trim() ||
                (draft.attachments.some((att) => att.type === 'image')
                  ? t('chat.imagePreview')
                  : t('chat.filePreview'))
              : '';
            const preview = liveText || formatMessagePreview(item.lastMessage, t);
            const timeText = formatRelativeTime(
              (hasDraft ? draft?.updatedAt : undefined) ?? item.lastMessageAt ?? item.updatedAt,
              t,
              locale,
            );
            const isBusy = Boolean(liveText);
            const isSelected = selectedChatId === item.id;

            return (
              <div
                key={item.id}
                onContextMenu={(e) => {
                  e.preventDefault();
                  setMenuTarget(item);
                }}
                className={cn(
                  'group relative flex items-center transition-colors',
                  isSelected
                    ? 'bg-[var(--accent-soft)]'
                    : 'hover:bg-[var(--fill-secondary)]',
                )}
              >
                <button
                  type="button"
                  onClick={() => navigate(`/chat/${item.id}`)}
                  className="flex min-w-0 flex-1 items-center gap-2.5 border-0 bg-transparent px-3 py-2.5 text-left"
                >
                  <AvatarBadge
                    name={item.name}
                    seed={item.id}
                    assetId={item.avatarAssetId}
                    size={40}
                    online={isBusy}
                    dotColor="var(--accent)"
                  />

                  <div className="min-w-0 flex-1">
                    <div className="mb-1 flex items-center justify-between gap-2">
                      <div className="flex min-w-0 flex-1 items-center gap-1">
                        {item.pinned ? (
                          <AppIcon name="pin-filled" size={13} color="var(--accent)" />
                        ) : null}
                        <span className="truncate text-[14px] font-semibold text-[var(--text-primary)]">
                          {item.name}
                        </span>
                      </div>
                      <span className="tabular-nums shrink-0 text-[11.5px] text-[var(--text-tertiary)]">
                        {timeText}
                      </span>
                    </div>

                    <div className="flex items-center justify-between gap-2">
                      <p
                        className="min-w-0 flex-1 truncate text-[13px]"
                        style={{
                          color: isBusy ? 'var(--accent)' : 'var(--text-secondary)',
                        }}
                      >
                        {!isBusy && hasDraft ? (
                          <>
                            <span className="font-semibold text-[var(--danger)]">
                              {t('chats.draftPrefix')}{' '}
                            </span>
                            {draftSummary}
                          </>
                        ) : (
                          preview
                        )}
                      </p>

                      {item.unreadCount > 0 ? (
                        <span
                          className="tabular-nums flex h-[22px] min-w-[22px] shrink-0 items-center justify-center rounded-full px-1.5 text-[11.5px] font-bold text-white"
                          style={{ backgroundColor: 'var(--accent-fill)' }}
                        >
                          {item.unreadCount > 99 ? '99+' : item.unreadCount}
                        </span>
                      ) : null}
                    </div>
                  </div>
                </button>

                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    setMenuTarget(item);
                  }}
                  aria-label={`${t('chat.moreActions')}: ${item.name}`}
                  className="yuki-pressable yuki-hover-reveal yuki-touch-target mr-2 flex size-8 shrink-0 items-center justify-center rounded-full border-0 bg-transparent hover:bg-[var(--fill-subtle)]"
                >
                  <AppIcon name="more" size={18} color="var(--text-tertiary)" />
                </button>
              </div>
            );
          })}
        </div>
      ) : !bootstrapping && displayedMessageHits.length === 0 ? (
        <div className="flex flex-col items-center gap-3.5 pt-[72px]">
          <div
            className="flex size-[60px] items-center justify-center rounded-full"
            style={{ backgroundColor: 'var(--accent-soft)' }}
          >
            <AppIcon name="chat-filled" size={28} color="var(--accent)" />
          </div>
          <p className="text-[15px] font-semibold text-[var(--text-primary)]">
            {query ? t('chats.noMatches') : t('chats.empty')}
          </p>
          {!query ? (
            <button
              type="button"
              onClick={() => navigate('/assistant/new')}
              className="yuki-pressable mt-1 flex h-[44px] items-center justify-center border-0 px-6 text-[13px] font-semibold text-white"
              style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
            >
              {t('chats.createFirst')}
            </button>
          ) : null}
        </div>
      ) : null}

      {/* Message History Search Hits */}
      {displayedMessageHits.length > 0 ? (
        <div className="mt-[18px] flex flex-col gap-2">
          <p className="ml-3 text-[12px] font-semibold text-[var(--text-secondary)]">
            {t('chats.searchHistoryTitle', { count: displayedMessageHits.length })}
          </p>
          <div
            className="overflow-hidden bg-[var(--card-surface)]"
            style={{ borderRadius: Radii.card }}
          >
            {displayedMessageHits.map((hit) => {
              const target = assistantById.get(hit.assistantId);
              if (!target) return null;
              return (
                <button
                  key={`${hit.assistantId}:${hit.seq}`}
                  type="button"
                  onClick={() => navigate(`/chat/${hit.assistantId}?jumpSeq=${hit.seq}`)}
                  className="yuki-pressable flex w-full items-center gap-3 border-0 bg-transparent px-3.5 py-3 text-left hover:bg-[var(--fill-secondary)]"
                >
                  <AvatarBadge
                    name={target.name}
                    seed={target.id}
                    assetId={target.avatarAssetId}
                    size={44}
                  />
                  <div className="min-w-0 flex-1">
                    <div className="mb-1 flex items-center justify-between gap-2">
                      <span className="truncate text-[14px] font-semibold text-[var(--text-primary)]">
                        {target.name}
                      </span>
                      <span className="tabular-nums shrink-0 text-[11.5px] text-[var(--text-tertiary)]">
                        {formatRelativeTime(hit.message.createdAt, t, locale)}
                      </span>
                    </div>
                    <p className="line-clamp-2 text-[13px] text-[var(--text-secondary)]">
                      {hit.snippet}
                    </p>
                  </div>
                </button>
              );
            })}
          </div>
        </div>
      ) : null}

      {/* Action Sheet Modal */}
      <GlassModal
        visible={menuTarget !== null}
        onClose={() => setMenuTarget(null)}
        position="bottom"
        ariaLabel={menuTarget?.name}
      >
        {menuTarget ? (
          <div className="flex flex-col gap-0.5 pt-0.5">
            <h2 className="pb-2.5 text-center text-[14px] font-bold text-[var(--text-primary)]">
              {menuTarget.name}
            </h2>

            <button
              type="button"
              onClick={() => void handleTogglePin(menuTarget)}
              className="yuki-pressable flex h-[48px] w-full items-center gap-3 border-0 bg-transparent px-1 text-left"
            >
              <AppIcon
                name={menuTarget.pinned ? 'pin-filled' : 'pin'}
                size={19}
                color="var(--accent)"
              />
              <span className="text-[13.5px] font-medium text-[var(--text-primary)]">
                {menuTarget.pinned ? t('chats.unpin') : t('chats.pinChat')}
              </span>
            </button>

            <button
              type="button"
              onClick={() => {
                const id = menuTarget.id;
                setMenuTarget(null);
                navigate(`/assistant/${id}/schedules`);
              }}
              className="yuki-pressable flex h-[48px] w-full items-center gap-3 border-0 bg-transparent px-1 text-left"
            >
              <AppIcon name="clock" size={19} color="var(--warning)" />
              <span className="text-[13.5px] font-medium text-[var(--text-primary)]">
                {t('schedule.title')}
              </span>
            </button>

            <button
              type="button"
              onClick={() => {
                const id = menuTarget.id;
                setMenuTarget(null);
                navigate(`/assistant/${id}`);
              }}
              className="yuki-pressable flex h-[48px] w-full items-center gap-3 border-0 bg-transparent px-1 text-left"
            >
              <AppIcon name="person" size={19} color="var(--text-primary)" />
              <span className="text-[13.5px] font-medium text-[var(--text-primary)]">
                {t('assistant.details')}
              </span>
            </button>

            <button
              type="button"
              onClick={() => {
                const target = menuTarget;
                setMenuTarget(null);
                setDeleteTarget(target);
              }}
              className="yuki-pressable flex h-[48px] w-full items-center gap-3 border-0 bg-transparent px-1 text-left"
            >
              <AppIcon name="trash" size={19} color="var(--danger)" />
              <span className="text-[13.5px] font-medium text-[var(--danger)]">
                {t('assistant.delete')}
              </span>
            </button>
          </div>
        ) : null}
      </GlassModal>

      <GlassConfirmModal
        visible={deleteTarget !== null}
        title={
          deleteTarget
            ? t('common.deleteNamed', { name: deleteTarget.name })
            : t('assistant.delete')
        }
        message={t('assistant.deleteMessage')}
        confirmText={t('common.delete')}
        loading={deleting}
        onConfirm={() => void handleConfirmDelete()}
        onCancel={() => setDeleteTarget(null)}
      />
      </div>
    </div>
  );
}
