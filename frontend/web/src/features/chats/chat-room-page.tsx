import {
  formatAssistantLiveStatus,
  formatChatTimestamp,
  Radii,
  shouldShowChatTimestamp,
  type Assistant,
  type DraftAttachment,
  type Message,
  type MessagePart,
  type MessageSearchHit,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate, useParams, useSearchParams } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { GlassModal } from '@/components/glass/glass-modal.tsx';
import {
  FloatingNavCircle,
  FloatingTopBar,
  LiquidGlassSurface,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { ApprovalCard } from '@/features/chats/approval-card.tsx';
import { GlassComposer } from '@/features/chats/glass-composer.tsx';
import { MessageBubble } from '@/features/chats/message-bubble.tsx';
import { useIsRegularWidth } from '@/layouts/adaptive-shell.tsx';
import { useChat } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const QUICK_STARTERS = [
  'chat.suggestIntro',
  'chat.suggestNews',
  'chat.suggestReminder',
] as const;

function ZoomableLightbox({ uri, onClose }: { uri: string | null; onClose: () => void }) {
  const [zoom, setZoom] = useState(1);

  useEffect(() => {
    setZoom(1);
    if (!uri) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [uri, onClose]);

  if (!uri) return null;

  return (
    <div
      role="dialog"
      aria-modal="true"
      onClick={onClose}
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/92"
    >
      <div
        className="absolute inset-x-4 top-3 z-10 flex items-center justify-between"
        onClick={(e) => e.stopPropagation()}
      >
        <button
          type="button"
          onClick={onClose}
          className="yuki-pressable flex size-10 items-center justify-center rounded-full border-0 bg-white/16 text-white"
        >
          <AppIcon name="close" size={20} color="#FFFFFF" />
        </button>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => setZoom((z) => (z > 1 ? 1 : 2))}
            className="yuki-pressable flex size-10 items-center justify-center rounded-full border-0 bg-white/16 text-white"
          >
            <AppIcon name={zoom > 1 ? 'contract' : 'expand'} size={18} color="#FFFFFF" />
          </button>
          <a
            href={uri}
            target="_blank"
            rel="noopener noreferrer"
            className="yuki-pressable flex size-10 items-center justify-center rounded-full bg-white/16 text-white"
          >
            <AppIcon name="share" size={19} color="#FFFFFF" />
          </a>
        </div>
      </div>

      <img
        src={uri}
        alt=""
        onClick={(e) => {
          e.stopPropagation();
          setZoom((z) => (z > 1 ? 1 : 2));
        }}
        className="max-h-[84vh] max-w-[92vw] cursor-zoom-in object-contain transition-transform duration-200"
        style={{ transform: `scale(${zoom})` }}
      />
    </div>
  );
}

/**
 * 1:1 Web mirror of frontend/app/src/app/chat/[id].tsx:
 * Floating glass top pills (Back / Avatar+Status pill / Search+Schedules+Browser circles),
 * in-chat floating search pill, welcome screen with 3 starter pills, bottom-anchored timeline,
 * floating scroll-to-bottom pill with unread badge, floating GlassComposer, action sheet & lightbox.
 */
export function ChatRoomPage() {
  const { t, locale } = useAppTranslation();
  const { id: assistantId } = useParams<{ id: string }>();
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const isRegular = useIsRegularWidth();

  const {
    assistants,
    wsState,
    messagesByAssistant,
    draftsByAssistant,
    activeRuns,
    approvalsByAssistant,
    loadMessages,
    loadPendingApprovals,
    decideApproval,
    searchMessages,
    ensureMessageSeqLoaded,
    setAssistantDraft,
    clearAssistantDraft,
    sendMessage,
    retryMessage,
    discardFailedMessage,
    markRead,
    cancelActiveRun,
    upsertAssistantLocal,
    setActiveChatId,
  } = useChat();

  const [fallbackAssistant, setFallbackAssistant] = useState<Assistant | null>(null);
  const [loadingInitial, setLoadingInitial] = useState(true);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [hasMoreOlder, setHasMoreOlder] = useState(true);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [replyTarget, setReplyTarget] = useState<Message | null>(null);
  const [actionTarget, setActionTarget] = useState<Message | null>(null);
  const [showScrollBottom, setShowScrollBottom] = useState(false);
  const [unreadWhileScrolled, setUnreadWhileScrolled] = useState(0);
  const [searchOpen, setSearchOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [searchHits, setSearchHits] = useState<MessageSearchHit[]>([]);
  const [searchIndex, setSearchIndex] = useState(0);
  const [highlightedSeq, setHighlightedSeq] = useState<number | null>(null);

  const scrollerRef = useRef<HTMLDivElement>(null);
  const bottomSentinelRef = useRef<HTMLDivElement>(null);
  const atBottomRef = useRef(true);
  const prevCountRef = useRef(0);

  const assistant = useMemo(
    () => assistants.find((a) => a.id === assistantId) ?? fallbackAssistant,
    [assistants, assistantId, fallbackAssistant],
  );
  const messages = useMemo(
    () => (assistantId ? (messagesByAssistant[assistantId] ?? []) : []),
    [assistantId, messagesByAssistant],
  );
  const approvals = useMemo(
    () => (assistantId ? (approvalsByAssistant[assistantId] ?? []) : []),
    [assistantId, approvalsByAssistant],
  );
  const currentDraft = assistantId ? draftsByAssistant[assistantId] : undefined;
  const activeRun = assistantId ? activeRuns[assistantId] : undefined;

  const messageBySeq = useMemo(() => {
    const map = new Map<number, Message>();
    for (const msg of messages) {
      if (msg.seq > 0) map.set(Math.floor(msg.seq), msg);
    }
    return map;
  }, [messages]);

  const effectiveReplyTarget = useMemo(() => {
    if (replyTarget) return replyTarget;
    if (currentDraft?.replyToSeq) {
      return messageBySeq.get(Math.floor(currentDraft.replyToSeq)) ?? null;
    }
    return null;
  }, [replyTarget, currentDraft?.replyToSeq, messageBySeq]);

  const scrollToBottom = useCallback((smooth = true) => {
    bottomSentinelRef.current?.scrollIntoView({ behavior: smooth ? 'smooth' : 'auto' });
    setShowScrollBottom(false);
    setUnreadWhileScrolled(0);
    atBottomRef.current = true;
  }, []);

  const jumpToMessageSeq = useCallback(
    async (seq: number) => {
      if (!assistantId) return;
      await ensureMessageSeqLoaded(assistantId, seq);
      requestAnimationFrame(() => {
        const el = scrollerRef.current?.querySelector(`[data-seq="${seq}"]`);
        if (el) {
          el.scrollIntoView({ behavior: 'smooth', block: 'center' });
          setHighlightedSeq(seq);
          setTimeout(() => setHighlightedSeq((cur) => (cur === seq ? null : cur)), 2000);
        }
      });
    },
    [assistantId, ensureMessageSeqLoaded],
  );

  // Active chat lifecycle & initial load
  useEffect(() => {
    if (!assistantId) return;
    let active = true;
    setActiveChatId(assistantId);
    setLoadingInitial(true);
    setHasMoreOlder(true);
    setReplyTarget(null);
    setSearchOpen(false);
    setSearchQuery('');
    prevCountRef.current = 0;

    const ensureAsst = assistants.some((a) => a.id === assistantId)
      ? Promise.resolve()
      : yukiApi
          .getAssistant(assistantId)
          .then((a) => {
            if (active) {
              setFallbackAssistant(a);
              upsertAssistantLocal(a);
            }
          })
          .catch(() => undefined);

    Promise.all([ensureAsst, loadMessages(assistantId), loadPendingApprovals(assistantId)])
      .then(([, loaded]) => {
        if (!active) return;
        if (loaded.length < 50) setHasMoreOlder(false);
        const jumpParam = searchParams.get('jumpSeq');
        const parsedJump = jumpParam ? Number(jumpParam) : Number.NaN;
        if (Number.isFinite(parsedJump) && parsedJump > 0) {
          void jumpToMessageSeq(Math.floor(parsedJump));
        } else {
          requestAnimationFrame(() => scrollToBottom(false));
        }
      })
      .finally(() => {
        if (active) setLoadingInitial(false);
      });

    return () => {
      active = false;
      setActiveChatId(null);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [assistantId]);

  // Auto-scroll when new messages arrive while pinned near bottom
  useEffect(() => {
    if (!assistantId || messages.length === 0) return;
    const latest = messages[messages.length - 1];
    if (latest.seq > 0) {
      markRead(assistantId, latest.seq);
    }
    if (messages.length > prevCountRef.current) {
      const added = messages.length - prevCountRef.current;
      if (atBottomRef.current || latest.role === 'user') {
        requestAnimationFrame(() => scrollToBottom(prevCountRef.current > 0));
      } else {
        setUnreadWhileScrolled((c) => c + added);
      }
    }
    prevCountRef.current = messages.length;
  }, [assistantId, messages, markRead, scrollToBottom]);

  // In-chat search debounce
  useEffect(() => {
    const q = searchQuery.trim();
    if (!assistantId || !q) {
      setSearchHits([]);
      setSearchIndex(0);
      return;
    }
    let active = true;
    const timer = setTimeout(() => {
      searchMessages(q, assistantId, 60)
        .then((hits) => {
          if (active) {
            setSearchHits(hits);
            setSearchIndex(0);
          }
        })
        .catch(() => {
          if (active) setSearchHits([]);
        });
    }, 180);
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [assistantId, searchQuery, searchMessages]);

  const handleLoadOlder = async () => {
    if (!assistantId || loadingOlder || !hasMoreOlder) return;
    const oldest = messages.find((m) => m.seq > 0);
    if (!oldest) return;
    setLoadingOlder(true);
    const el = scrollerRef.current;
    const prevHeight = el?.scrollHeight ?? 0;
    try {
      const older = await loadMessages(assistantId, oldest.seq);
      if (older.length < 50) setHasMoreOlder(false);
      if (el && older.length > 0) {
        requestAnimationFrame(() => {
          el.scrollTop = el.scrollHeight - prevHeight;
        });
      }
    } finally {
      setLoadingOlder(false);
    }
  };

  const handleScroll = () => {
    const el = scrollerRef.current;
    if (!el) return;
    const distanceFromBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
    const nearBottom = distanceFromBottom < 120;
    atBottomRef.current = nearBottom;
    setShowScrollBottom(!nearBottom);
    if (nearBottom && unreadWhileScrolled > 0) {
      setUnreadWhileScrolled(0);
    }
    if (el.scrollTop < 120 && hasMoreOlder && !loadingOlder && messages.length >= 20) {
      void handleLoadOlder();
    }
  };

  const handleDraftChange = useCallback(
    (nextText: string, nextAttachments: DraftAttachment[]) => {
      if (!assistantId) return;
      setAssistantDraft(assistantId, {
        text: nextText,
        attachments: nextAttachments,
        replyToSeq:
          effectiveReplyTarget && effectiveReplyTarget.seq > 0
            ? Math.floor(effectiveReplyTarget.seq)
            : null,
      });
    },
    [assistantId, effectiveReplyTarget, setAssistantDraft],
  );

  const handleSetReplyTarget = useCallback(
    (msg: Message | null) => {
      setReplyTarget(msg);
      if (!assistantId) return;
      const existing = draftsByAssistant[assistantId];
      setAssistantDraft(assistantId, {
        text: existing?.text ?? '',
        attachments: existing?.attachments ?? [],
        replyToSeq: msg && msg.seq > 0 ? Math.floor(msg.seq) : null,
      });
    },
    [assistantId, draftsByAssistant, setAssistantDraft],
  );

  const handleSend = useCallback(
    async (text: string, parts: MessagePart[], replyToSeq?: number) => {
      if (!assistantId) return;
      clearAssistantDraft(assistantId);
      setReplyTarget(null);
      await sendMessage(assistantId, text, parts, replyToSeq);
    },
    [assistantId, clearAssistantDraft, sendMessage],
  );

  const handleStepSearch = (delta: number) => {
    if (searchHits.length === 0) return;
    const nextIdx = (searchIndex + delta + searchHits.length) % searchHits.length;
    setSearchIndex(nextIdx);
    const target = searchHits[nextIdx];
    if (target) void jumpToMessageSeq(target.seq);
  };

  const liveStatus = formatAssistantLiveStatus(assistant?.status, activeRun?.toolName, t);
  const isRunning = Boolean(liveStatus || activeRun);
  const subLabel =
    liveStatus ||
    (wsState === 'reconnecting'
      ? t('chats.reconnecting')
      : assistant?.bio || t('assistant.details'));

  return (
    <div className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
      {/* 1:1 Floating Liquid Glass Top Bar */}
      <div className="pointer-events-none absolute inset-x-0 top-0 z-20 flex flex-col gap-2 px-3.5 pt-3">
        <FloatingTopBar
          className="static px-0 pt-0"
          left={
            !isRegular ? (
              <FloatingNavCircle onClick={() => navigate('/chats')} ariaLabel={t('common.back')} size={44}>
                <AppIcon name="back" size={20} color="var(--text-primary)" />
              </FloatingNavCircle>
            ) : (
              <div className="size-1" />
            )
          }
          center={
            <button
              type="button"
              onClick={() => assistantId && navigate(`/assistant/${assistantId}`)}
              className="yuki-pressable yuki-glass-island flex max-w-[260px] items-center gap-2 rounded-full border-0 py-1.5 pr-3.5 pl-1.5 text-left"
            >
              <AvatarBadge
                name={assistant?.name ?? t('chat.assistant')}
                seed={assistantId}
                assetId={assistant?.avatarAssetId}
                size={32}
              />
              <div className="min-w-0 flex-1">
                <p className="truncate text-[15px] leading-tight font-bold text-[var(--text-primary)]">
                  {assistant?.name ?? t('chat.newConversation')}
                </p>
                <div className="flex items-center gap-1.5">
                  {isRunning ? (
                    <span className="yuki-live-dot size-1.5 shrink-0 rounded-full bg-[var(--accent)]" />
                  ) : null}
                  <p
                    className="truncate text-[11.5px] leading-tight"
                    style={{
                      color: isRunning ? 'var(--accent)' : 'var(--text-secondary)',
                      fontWeight: isRunning ? 600 : 500,
                    }}
                  >
                    {subLabel}
                  </p>
                </div>
              </div>
            </button>
          }
          right={
            <div className="flex items-center gap-2">
              <FloatingNavCircle
                onClick={() => {
                  setSearchOpen((prev) => {
                    const next = !prev;
                    if (!next) {
                      setSearchQuery('');
                      setSearchHits([]);
                      setSearchIndex(0);
                    }
                    return next;
                  });
                }}
                ariaLabel={t('chats.search')}
                size={44}
              >
                <AppIcon
                  name={searchOpen ? 'close' : 'search'}
                  size={18}
                  color={searchOpen ? 'var(--accent)' : 'var(--text-primary)'}
                />
              </FloatingNavCircle>

              <FloatingNavCircle
                onClick={() => assistantId && navigate(`/assistant/${assistantId}/schedules`)}
                ariaLabel={t('schedule.title')}
                size={44}
              >
                <AppIcon name="clock" size={19} color="var(--text-primary)" />
              </FloatingNavCircle>
            </div>
          }
        />

        {/* In-chat Floating Search Pill Bar */}
        {searchOpen ? (
          <div className="pointer-events-auto mx-auto w-full max-w-[520px]">
            <LiquidGlassSurface
              variant="island"
              radius={Radii.pill}
              floating
              className="flex h-[40px] items-center gap-2 px-3.5"
            >
              <AppIcon name="search" size={16} color="var(--text-tertiary)" />
              <input
                type="search"
                autoFocus
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' && searchHits.length > 0) {
                    void jumpToMessageSeq(searchHits[searchIndex]?.seq ?? searchHits[0].seq);
                  }
                }}
                placeholder={t('chat.searchHistoryPlaceholder')}
                className="h-full min-w-0 flex-1 border-0 bg-transparent text-[14.5px] text-[var(--text-primary)] placeholder:text-[var(--text-tertiary)] focus:outline-none"
              />
              {searchQuery.trim() ? (
                <span className="tabular-nums shrink-0 text-[12px] font-semibold text-[var(--text-secondary)]">
                  {searchHits.length > 0
                    ? `${searchIndex + 1}/${searchHits.length}`
                    : t('chat.searchNoResults')}
                </span>
              ) : null}
              {searchHits.length > 1 ? (
                <div className="flex items-center gap-0.5">
                  <button
                    type="button"
                    onClick={() => handleStepSearch(1)}
                    className="flex size-6 items-center justify-center border-0 bg-transparent"
                  >
                    <AppIcon name="back" size={15} color="var(--text-primary)" />
                  </button>
                  <button
                    type="button"
                    onClick={() => handleStepSearch(-1)}
                    className="flex size-6 items-center justify-center border-0 bg-transparent"
                  >
                    <AppIcon name="chevron-right" size={15} color="var(--text-primary)" />
                  </button>
                </div>
              ) : null}
            </LiquidGlassSurface>
          </div>
        ) : null}
      </div>

      {/* Scrollable Timeline */}
      <div
        ref={scrollerRef}
        onScroll={handleScroll}
        className="min-h-0 flex-1 overflow-y-auto pt-[74px] pb-[112px]"
      >
        <div className="mx-auto flex min-h-full w-full max-w-[780px] flex-col">
          {loadingInitial && messages.length === 0 ? (
            <div className="flex flex-1 items-center justify-center">
              <Loader2 className="size-6 animate-spin text-[var(--accent)]" aria-hidden="true" />
            </div>
          ) : messages.length === 0 ? (
            /* 1:1 Welcome Screen */
            <div className="flex flex-1 flex-col items-center justify-center gap-2.5 px-6 text-center">
              <AvatarBadge
                name={assistant?.name ?? t('chat.assistant')}
                seed={assistantId}
                assetId={assistant?.avatarAssetId}
                size={74}
              />
              <h2 className="mt-1 text-[22px] font-bold text-[var(--text-primary)]">
                {assistant?.name ?? t('chat.newConversation')}
              </h2>
              {assistant?.bio ? (
                <p className="mb-2 max-w-[420px] text-[14px] leading-[20px] text-[var(--text-secondary)]">
                  {assistant.bio}
                </p>
              ) : null}

              <div className="mt-2 flex w-full max-w-[440px] flex-col gap-2.5">
                {QUICK_STARTERS.map((starter) => (
                  <button
                    key={starter}
                    type="button"
                    onClick={() => {
                      const content = t(starter);
                      void handleSend(content, [{ type: 'text', text: content }]);
                    }}
                    className="yuki-pressable flex w-full items-center justify-between gap-2.5 rounded-[18px] border-0 bg-[var(--card-surface)] px-4 py-3.5 text-left"
                  >
                    <span className="flex-1 text-[14.5px] font-medium text-[var(--text-primary)]">
                      {t(starter)}
                    </span>
                    <AppIcon name="send" size={14} color="var(--accent)" />
                  </button>
                ))}
              </div>
            </div>
          ) : (
            <div className="mt-auto flex flex-col">
              {loadingOlder ? (
                <div className="flex justify-center py-3.5">
                  <Loader2 className="size-4 animate-spin text-[var(--text-tertiary)]" />
                </div>
              ) : null}

              {messages.map((item, idx) => {
                const earlier = messages[idx - 1];
                const later = messages[idx + 1];
                const prevSameSender =
                  Boolean(earlier) &&
                  earlier.role === item.role &&
                  earlier.role !== 'system_event';
                const nextSameSender =
                  Boolean(later) &&
                  later.role === item.role &&
                  later.role !== 'system_event';
                const quoted = item.replyToSeq
                  ? (messageBySeq.get(Math.floor(item.replyToSeq)) ?? null)
                  : null;
                const timestampLabel =
                  item.role !== 'system_event' &&
                  shouldShowChatTimestamp(item.createdAt, earlier?.createdAt)
                    ? formatChatTimestamp(item.createdAt, t, locale)
                    : undefined;

                return (
                  <MessageBubble
                    key={item.id}
                    message={item}
                    assistantName={assistant?.name}
                    replyToMessage={quoted}
                    prevSameSender={prevSameSender}
                    nextSameSender={nextSameSender}
                    timestampLabel={timestampLabel}
                    highlighted={
                      highlightedSeq !== null &&
                      item.seq > 0 &&
                      Math.floor(item.seq) === highlightedSeq
                    }
                    onPreviewImage={setPreviewUrl}
                    onRetry={
                      assistantId ? (optId) => void retryMessage(assistantId, optId) : undefined
                    }
                    onQuickReply={handleSetReplyTarget}
                    onJumpToQuote={(seq) => void jumpToMessageSeq(seq)}
                    onOpenActions={setActionTarget}
                    onOpenBrowser={(targetAid) => {
                      const idToOpen = targetAid || assistantId;
                      if (idToOpen) navigate(`/assistant/${idToOpen}/browser`);
                    }}
                    onNotify={(msg) => toast(msg)}
                  />
                );
              })}

              {approvals.map((approval) => (
                <ApprovalCard
                  key={approval.id}
                  approval={approval}
                  onDecide={async (decision) => {
                    if (!assistantId) return;
                    await decideApproval(assistantId, approval.id, decision);
                  }}
                />
              ))}

              <div ref={bottomSentinelRef} className="h-2" />
            </div>
          )}
        </div>
      </div>

      {/* Bottom Floating Scroll-to-Bottom Button + Floating GlassComposer */}
      <div className="pointer-events-none absolute inset-x-0 bottom-0 z-20 flex flex-col">
        <div className="mx-auto w-full max-w-[780px]">
          {showScrollBottom ? (
            <div className="mb-2 flex justify-end pr-4">
              <div className="pointer-events-auto relative">
                <FloatingNavCircle
                  onClick={() => scrollToBottom(true)}
                  ariaLabel="Scroll to bottom"
                  size={40}
                >
                  <AppIcon name="chevron-down" size={20} color="var(--text-primary)" />
                </FloatingNavCircle>
                {unreadWhileScrolled > 0 ? (
                  <span
                    className="tabular-nums absolute -top-1.5 -right-1 flex h-[18px] min-w-[18px] items-center justify-center rounded-full px-1 text-[10.5px] font-bold text-white"
                    style={{ backgroundColor: 'var(--accent)' }}
                  >
                    {unreadWhileScrolled > 99 ? '99+' : unreadWhileScrolled}
                  </span>
                ) : null}
              </div>
            </div>
          ) : null}

          <div className="pointer-events-auto">
            <GlassComposer
              key={assistantId ?? 'composer'}
              initialText={currentDraft?.text ?? ''}
              initialAttachments={currentDraft?.attachments ?? []}
              replyTarget={effectiveReplyTarget}
              replySenderName={assistant?.name}
              isRunning={isRunning}
              onCancelRun={assistantId ? () => void cancelActiveRun(assistantId) : undefined}
              onCancelReply={() => handleSetReplyTarget(null)}
              onDraftChange={handleDraftChange}
              onSend={handleSend}
              onOpenSchedules={() =>
                assistantId && navigate(`/assistant/${assistantId}/schedules`)
              }
              onError={(msg) => toast.error(msg)}
            />
          </div>
        </div>
      </div>

      {/* Message Actions Sheet */}
      <GlassModal
        visible={actionTarget !== null}
        onClose={() => setActionTarget(null)}
        position="bottom"
      >
        {actionTarget ? (
          <div className="flex flex-col gap-0.5 py-0.5">
            {!actionTarget._optimistic ? (
              <button
                type="button"
                onClick={() => {
                  const target = actionTarget;
                  setActionTarget(null);
                  handleSetReplyTarget(target);
                }}
                className="yuki-pressable flex h-[48px] w-full items-center gap-3 border-0 bg-transparent px-1 text-left"
              >
                <AppIcon name="reply" size={19} color="var(--accent)" />
                <span className="text-[15.5px] font-medium text-[var(--text-primary)]">
                  {t('chat.reply')}
                </span>
              </button>
            ) : null}

            {actionTarget.contentText?.trim() ? (
              <button
                type="button"
                onClick={() => {
                  const content = actionTarget.contentText;
                  setActionTarget(null);
                  void navigator.clipboard?.writeText(content).then(() => toast(t('chat.copied')));
                }}
                className="yuki-pressable flex h-[48px] w-full items-center gap-3 border-0 bg-transparent px-1 text-left"
              >
                <AppIcon name="copy" size={19} color="var(--text-primary)" />
                <span className="text-[15.5px] font-medium text-[var(--text-primary)]">
                  {t('chat.copyText')}
                </span>
              </button>
            ) : null}

            {actionTarget._failed && assistantId ? (
              <>
                <button
                  type="button"
                  onClick={() => {
                    const optId = actionTarget.id;
                    setActionTarget(null);
                    void retryMessage(assistantId, optId);
                  }}
                  className="yuki-pressable flex h-[48px] w-full items-center gap-3 border-0 bg-transparent px-1 text-left"
                >
                  <AppIcon name="refresh" size={19} color="var(--accent)" />
                  <span className="text-[15.5px] font-medium text-[var(--accent)]">
                    {t('chat.resend')}
                  </span>
                </button>
                <button
                  type="button"
                  onClick={() => {
                    const optId = actionTarget.id;
                    setActionTarget(null);
                    discardFailedMessage(assistantId, optId);
                  }}
                  className="yuki-pressable flex h-[48px] w-full items-center gap-3 border-0 bg-transparent px-1 text-left"
                >
                  <AppIcon name="trash" size={19} color="var(--danger)" />
                  <span className="text-[15.5px] font-medium text-[var(--danger)]">
                    {t('chat.discardFailed')}
                  </span>
                </button>
              </>
            ) : null}
          </div>
        ) : null}
      </GlassModal>

      <ZoomableLightbox uri={previewUrl} onClose={() => setPreviewUrl(null)} />
    </div>
  );
}
