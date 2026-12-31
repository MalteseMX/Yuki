import {
  formatAssistantLiveStatus,
  formatChatTimestamp,
  shouldShowChatTimestamp,
  type Assistant,
  type DraftAttachment,
  type Message,
  type MessagePart,
  type MessageSearchHit,
} from '@yuki/core';
import {
  ArrowDown,
  ArrowUp,
  Brain,
  CalendarClock,
  ChevronDown,
  ChevronRight,
  ChevronUp,
  Globe,
  Loader2,
  PanelRight,
  Pencil,
  Search,
  Webhook,
  X,
} from 'lucide-react';
import { lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate, useParams, useSearchParams } from 'react-router';
import { toast } from 'sonner';
import { yukiApi } from '@/adapters/api.ts';
import { AvatarBadge } from '@/components/ui/avatar-badge.tsx';
import { Badge } from '@/components/ui/badge.tsx';
import { Button } from '@/components/ui/button.tsx';
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet.tsx';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip.tsx';
import { ApprovalCard } from '@/features/chats/approval-card.tsx';
import { GlassComposer } from '@/features/chats/glass-composer.tsx';
import { MessageBubble } from '@/features/chats/message-bubble.tsx';
import { ZoomableLightbox } from '@/features/chats/zoomable-lightbox.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { cn } from '@/lib/cn.ts';
import {
  useChatActions,
  useChatAssistants,
  useChatDrafts,
  useChatTimeline,
} from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const AssistantBrowserPage = lazy(
  () => import('@/features/assistant/assistant-browser-page.tsx'),
);

const QUICK_STARTERS = [
  'chat.suggestIntro',
  'chat.suggestNews',
  'chat.suggestReminder',
] as const;

function ChatRoomInner({ assistantId }: { assistantId: string }) {
  const { t, locale } = useAppTranslation();
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();

  const { assistants, wsState } = useChatAssistants();
  const { messagesByAssistant, activeRuns, approvalsByAssistant } = useChatTimeline();
  const { draftsByAssistant } = useChatDrafts();
  const {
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
  } = useChatActions();

  const [fallbackAssistant, setFallbackAssistant] = useState<Assistant | null>(null);
  const [loadingInitial, setLoadingInitial] = useState(true);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [hasMoreOlder, setHasMoreOlder] = useState(true);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [replyTarget, setReplyTarget] = useState<Message | null>(null);
  const [showScrollBottom, setShowScrollBottom] = useState(false);
  const [unreadWhileScrolled, setUnreadWhileScrolled] = useState(0);
  const [searchOpen, setSearchOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [searchHits, setSearchHits] = useState<MessageSearchHit[]>([]);
  const [searchIndex, setSearchIndex] = useState(0);
  const [highlightedSeq, setHighlightedSeq] = useState<number | null>(null);
  const [inspectorOpen, setInspectorOpen] = useState(false);
  const [browserSplitOpen, setBrowserSplitOpen] = useState(false);

  const scrollerRef = useRef<HTMLDivElement>(null);
  const bottomSentinelRef = useRef<HTMLDivElement>(null);
  const atBottomRef = useRef(true);
  const prevCountRef = useRef(0);
  const assistantsRef = useRef(assistants);
  const jumpParamRef = useRef(searchParams.get('jumpSeq'));

  useEffect(() => {
    assistantsRef.current = assistants;
  }, [assistants]);

  useEffect(() => {
    jumpParamRef.current = searchParams.get('jumpSeq');
  }, [searchParams]);

  const assistant = useMemo(
    () => assistants.find((a) => a.id === assistantId) ?? fallbackAssistant,
    [assistants, assistantId, fallbackAssistant],
  );
  const messages = useMemo(
    () => messagesByAssistant[assistantId] ?? [],
    [assistantId, messagesByAssistant],
  );
  const approvals = useMemo(
    () => approvalsByAssistant[assistantId] ?? [],
    [assistantId, approvalsByAssistant],
  );
  const currentDraft = draftsByAssistant[assistantId];
  const activeRun = activeRuns[assistantId];

  const messageBySeq = useMemo(() => {
    const map = new Map<number, Message>();
    for (const msg of messages) {
      if (msg.seq > 0) map.set(Math.floor(msg.seq), msg);
    }
    return map;
  }, [messages]);

  const draftReplySeq = currentDraft?.replyToSeq ?? null;
  const effectiveReplyTarget = useMemo(() => {
    if (replyTarget) return replyTarget;
    if (draftReplySeq) {
      return messageBySeq.get(Math.floor(draftReplySeq)) ?? null;
    }
    return null;
  }, [replyTarget, draftReplySeq, messageBySeq]);

  const scrollToBottom = useCallback((smooth = true) => {
    bottomSentinelRef.current?.scrollIntoView({ behavior: smooth ? 'smooth' : 'auto' });
    setShowScrollBottom(false);
    setUnreadWhileScrolled(0);
    atBottomRef.current = true;
  }, []);

  const jumpToMessageSeq = useCallback(
    async (seq: number) => {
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

  useEffect(() => {
    let active = true;
    setActiveChatId(assistantId);
    prevCountRef.current = 0;

    const ensureAsst = assistantsRef.current.some((a) => a.id === assistantId)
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
        const jumpParam = jumpParamRef.current;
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
  }, [
    assistantId,
    jumpToMessageSeq,
    loadMessages,
    loadPendingApprovals,
    scrollToBottom,
    setActiveChatId,
    upsertAssistantLocal,
  ]);

  useEffect(() => {
    if (messages.length === 0) return;
    const latest = messages[messages.length - 1];
    if (latest.seq > 0) {
      markRead(assistantId, latest.seq);
    }
    if (messages.length > prevCountRef.current) {
      const added = messages.length - prevCountRef.current;
      if (atBottomRef.current || latest.role === 'user') {
        requestAnimationFrame(() => scrollToBottom(prevCountRef.current > 0));
      } else {
        queueMicrotask(() => setUnreadWhileScrolled((c) => c + added));
      }
    }
    prevCountRef.current = messages.length;
  }, [assistantId, messages, markRead, scrollToBottom]);

  const trimmedSearchQuery = searchQuery.trim();
  useEffect(() => {
    if (!trimmedSearchQuery) return;
    let active = true;
    const timer = setTimeout(() => {
      searchMessages(trimmedSearchQuery, assistantId, 60)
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
  }, [assistantId, trimmedSearchQuery, searchMessages]);

  const activeSearchHits = trimmedSearchQuery ? searchHits : [];
  const activeSearchIdx =
    activeSearchHits.length > 0 ? Math.min(searchIndex, activeSearchHits.length - 1) : 0;

  const handleLoadOlder = async () => {
    if (loadingOlder || !hasMoreOlder) return;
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
      clearAssistantDraft(assistantId);
      setReplyTarget(null);
      await sendMessage(assistantId, text, parts, replyToSeq);
    },
    [assistantId, clearAssistantDraft, sendMessage],
  );

  const handleStepSearch = (delta: number) => {
    if (activeSearchHits.length === 0) return;
    const nextIdx = (activeSearchIdx + delta + activeSearchHits.length) % activeSearchHits.length;
    setSearchIndex(nextIdx);
    const target = activeSearchHits[nextIdx];
    if (target) void jumpToMessageSeq(target.seq);
  };

  const handleOpenBrowser = (targetAid?: string) => {
    const idToOpen = targetAid || assistantId;
    if (idToOpen === assistantId && window.innerWidth >= 1024) {
      setBrowserSplitOpen(true);
    } else {
      navigate(`/assistant/${idToOpen}/browser`);
    }
  };

  const liveStatus = formatAssistantLiveStatus(assistant?.status, activeRun?.toolName, t);
  const isRunning = Boolean(liveStatus || activeRun);
  const subLabel =
    wsState === 'reconnecting'
      ? t('chat.reconnecting')
      : liveStatus
        ? liveStatus
        : wsState === 'disconnected'
          ? t('chat.offline')
          : t('chat.online');

  return (
    <div className="flex h-full w-full overflow-hidden bg-(--bg)">
      {/* Main Chat Column */}
      <div className="relative flex min-w-0 flex-1 flex-col overflow-hidden">
        <WorkspaceTopBar
          left={
            <button
              type="button"
              onClick={() => setInspectorOpen(true)}
              className="flex min-w-0 items-center gap-2.5 rounded-[10px] border-0 bg-transparent px-1.5 py-1 text-left transition-colors hover:bg-(--fill-2)"
            >
              <AvatarBadge
                name={assistant?.name ?? t('chat.assistant')}
                seed={assistantId}
                assetId={assistant?.avatarAssetId}
                size={28}
              />
              <div className="min-w-0">
                <div className="flex items-center gap-2">
                  <span className="truncate text-[14px] font-semibold tracking-[-0.01em] text-foreground">
                    {assistant?.name ?? t('chat.newConversation')}
                  </span>
                  <span
                    className={cn(
                      'inline-flex shrink-0 items-center gap-1 text-[11.5px]',
                      wsState === 'reconnecting'
                        ? 'font-medium text-(--status-warning-fg)'
                        : isRunning
                          ? 'font-medium text-(--accent-text)'
                          : 'text-muted-foreground',
                    )}
                  >
                    {isRunning || wsState === 'reconnecting' ? (
                      <span
                        className={cn(
                          'yuki-live-dot size-1.5 rounded-full',
                          wsState === 'reconnecting' ? 'bg-(--orange)' : 'bg-(--accent)',
                        )}
                      />
                    ) : null}
                    {subLabel}
                  </span>
                </div>
              </div>
            </button>
          }
          right={
            <div className="flex items-center gap-1">
              <Tooltip>
                <TooltipTrigger
                  render={
                    <Button
                      type="button"
                      variant={searchOpen ? 'secondary' : 'ghost'}
                      size="icon-sm"
                      aria-label={searchOpen ? t('common.close') : t('chats.search')}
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
                    />
                  }
                >
                  {searchOpen ? (
                    <X className="size-4" strokeWidth={1.75} />
                  ) : (
                    <Search className="size-4" strokeWidth={1.75} />
                  )}
                </TooltipTrigger>
                <TooltipContent>{t('chats.search')}</TooltipContent>
              </Tooltip>

              <Tooltip>
                <TooltipTrigger
                  render={
                    <Button
                      type="button"
                      variant={browserSplitOpen ? 'secondary' : 'ghost'}
                      size="icon-sm"
                      aria-label={t('assistant.browser')}
                      onClick={() => {
                        if (window.innerWidth >= 1024) {
                          setBrowserSplitOpen((v) => !v);
                        } else {
                          navigate(`/assistant/${assistantId}/browser`);
                        }
                      }}
                    />
                  }
                >
                  <Globe className="size-4" strokeWidth={1.75} />
                </TooltipTrigger>
                <TooltipContent>{t('assistant.browser')}</TooltipContent>
              </Tooltip>

              <Tooltip>
                <TooltipTrigger
                  render={
                    <Button
                      type="button"
                      variant={inspectorOpen ? 'secondary' : 'ghost'}
                      size="icon-sm"
                      aria-label={t('assistant.details')}
                      onClick={() => setInspectorOpen(true)}
                    />
                  }
                >
                  <PanelRight className="size-4" strokeWidth={1.75} />
                </TooltipTrigger>
                <TooltipContent>{t('assistant.details')}</TooltipContent>
              </Tooltip>
            </div>
          }
        />

        {/* Inline In-Chat Search Strip */}
        {searchOpen ? (
          <div className="flex shrink-0 items-center justify-center border-b border-(--separator)/60 bg-(--bg) px-4 py-2">
            <div className="flex h-8 w-full max-w-[540px] items-center gap-2 rounded-[9px] bg-(--fill-2) px-3">
              <Search className="size-3.5 shrink-0 text-muted-foreground" strokeWidth={1.75} />
              <input
                type="search"
                autoFocus
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                aria-label={t('chat.searchHistoryPlaceholder')}
                onKeyDown={(e) => {
                  if (
                    e.key === 'Enter' &&
                    !e.nativeEvent.isComposing &&
                    e.keyCode !== 229 &&
                    activeSearchHits.length > 0
                  ) {
                    e.preventDefault();
                    void jumpToMessageSeq(
                      activeSearchHits[activeSearchIdx]?.seq ?? activeSearchHits[0].seq,
                    );
                  }
                }}
                placeholder={t('chat.searchHistoryPlaceholder')}
                className="h-full min-w-0 flex-1 border-0 bg-transparent text-[13px] text-foreground placeholder:text-(--placeholder) focus:outline-none"
              />
              {trimmedSearchQuery ? (
                <span className="tabular-nums shrink-0 text-[11.5px] font-medium text-muted-foreground">
                  {activeSearchHits.length > 0
                    ? `${activeSearchIdx + 1}/${activeSearchHits.length}`
                    : t('chat.searchNoResults')}
                </span>
              ) : null}
              {activeSearchHits.length > 1 ? (
                <div className="flex items-center gap-0.5">
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-xs"
                    onClick={() => handleStepSearch(1)}
                    aria-label={t('chat.prevMatch')}
                  >
                    <ChevronUp className="size-3.5" strokeWidth={1.75} />
                  </Button>
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-xs"
                    onClick={() => handleStepSearch(-1)}
                    aria-label={t('chat.nextMatch')}
                  >
                    <ChevronDown className="size-3.5" strokeWidth={1.75} />
                  </Button>
                </div>
              ) : null}
            </div>
          </div>
        ) : null}

        {/* Scrollable Timeline */}
        <div
          ref={scrollerRef}
          onScroll={handleScroll}
          className="relative min-h-0 flex-1 overflow-y-auto px-2 py-4"
        >
          <div className="mx-auto flex min-h-full w-full max-w-[740px] flex-col">
            {loadingInitial && messages.length === 0 ? (
              <div className="flex flex-1 items-center justify-center">
                <Loader2 className="size-5 animate-spin text-muted-foreground" aria-hidden="true" />
              </div>
            ) : messages.length === 0 ? (
              <div className="flex flex-1 flex-col items-center justify-center gap-3 px-6 text-center">
                <AvatarBadge
                  name={assistant?.name ?? t('chat.assistant')}
                  seed={assistantId}
                  assetId={assistant?.avatarAssetId}
                  size={64}
                />
                <div>
                  <h2 className="text-[18px] font-semibold tracking-[-0.015em] text-foreground">
                    {assistant?.name ?? t('chat.newConversation')}
                  </h2>
                  {assistant?.bio ? (
                    <p className="mt-1 max-w-[440px] text-[13px] leading-relaxed text-muted-foreground">
                      {assistant.bio}
                    </p>
                  ) : null}
                </div>

                <div className="mt-3 grid w-full max-w-[520px] grid-cols-1 gap-2 sm:grid-cols-3">
                  {QUICK_STARTERS.map((starter) => (
                    <button
                      key={starter}
                      type="button"
                      onClick={() => {
                        const content = t(starter);
                        void handleSend(content, [{ type: 'text', text: content }]);
                      }}
                      className="flex flex-col justify-between gap-2 rounded-[14px] border-0 bg-(--bg-2) p-3.5 text-left transition-colors hover:bg-(--fill)"
                    >
                      <span className="text-[12.5px] leading-snug font-medium text-foreground">
                        {t(starter)}
                      </span>
                      <ArrowUp
                        className="size-3.5 self-end text-muted-foreground"
                        strokeWidth={1.75}
                        aria-hidden="true"
                      />
                    </button>
                  ))}
                </div>
              </div>
            ) : (
              <div className="mt-auto flex flex-col">
                {loadingOlder ? (
                  <div className="flex justify-center py-3">
                    <Loader2 className="size-4 animate-spin text-muted-foreground" aria-hidden="true" />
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
                      onRetry={(optId) => void retryMessage(assistantId, optId)}
                      onDiscardFailed={(optId) => discardFailedMessage(assistantId, optId)}
                      onQuickReply={handleSetReplyTarget}
                      onJumpToQuote={(seq) => void jumpToMessageSeq(seq)}
                      onOpenBrowser={handleOpenBrowser}
                      onNotify={(msg) => toast(msg)}
                    />
                  );
                })}

                {approvals.map((approval) => (
                  <ApprovalCard
                    key={approval.id}
                    approval={approval}
                    onDecide={async (decision) => {
                      await decideApproval(assistantId, approval.id, decision);
                    }}
                  />
                ))}

                <div ref={bottomSentinelRef} className="h-2" />
              </div>
            )}
          </div>

          {/* Scroll to bottom floating pill */}
          {showScrollBottom ? (
            <div className="sticky bottom-3 flex justify-end pr-4">
              <div className="relative">
                <Button
                  type="button"
                  variant="secondary"
                  size="icon-sm"
                  onClick={() => scrollToBottom(true)}
                  aria-label={t('chat.scrollToBottom')}
                  className="rounded-full bg-(--bg-elevated) shadow-(--shadow-popover)"
                >
                  <ArrowDown className="size-4" strokeWidth={1.75} />
                </Button>
                {unreadWhileScrolled > 0 ? (
                  <span className="tabular-nums absolute -top-1.5 -right-1 flex h-[18px] min-w-[18px] items-center justify-center rounded-full bg-primary px-1 text-[10px] font-semibold text-primary-foreground">
                    {unreadWhileScrolled > 99 ? '99+' : unreadWhileScrolled}
                  </span>
                ) : null}
              </div>
            </div>
          ) : null}
        </div>

        {/* Minimalist Integrated Composer */}
        <div className="shrink-0 bg-(--bg)">
          <div className="mx-auto w-full max-w-[740px]">
            <GlassComposer
              key={assistantId}
              initialText={currentDraft?.text ?? ''}
              initialAttachments={currentDraft?.attachments ?? []}
              replyTarget={effectiveReplyTarget}
              replySenderName={assistant?.name}
              isRunning={isRunning}
              onCancelRun={() => void cancelActiveRun(assistantId)}
              onCancelReply={() => handleSetReplyTarget(null)}
              onDraftChange={handleDraftChange}
              onSend={handleSend}
              onOpenSchedules={() => navigate(`/assistant/${assistantId}/schedules`)}
              onError={(msg) => toast.error(msg)}
            />
          </div>
        </div>
      </div>

      {/* Desktop Side-by-Side Live Browser Sandbox Split Pane */}
      {browserSplitOpen ? (
        <aside
          aria-label={t('assistant.browser')}
          className="hidden h-full w-[48%] min-w-[420px] max-w-[760px] shrink-0 border-l border-(--separator)/70 lg:flex"
        >
          <Suspense
            fallback={
              <div className="flex h-full w-full items-center justify-center bg-[#0c0c0e]">
                <Loader2 className="size-6 animate-spin text-[#409CFF]" aria-hidden="true" />
              </div>
            }
          >
            <AssistantBrowserPage
              assistantIdOverride={assistantId}
              embedded
              onCloseSplit={() => setBrowserSplitOpen(false)}
            />
          </Suspense>
        </aside>
      ) : null}

      {/* Assistant Inspector Right Sheet */}
      <Sheet open={inspectorOpen} onOpenChange={setInspectorOpen}>
        <SheetContent className="flex flex-col sm:max-w-[380px]">
          <SheetHeader>
            <div className="flex items-center gap-3">
              <AvatarBadge
                name={assistant?.name ?? t('chat.assistant')}
                seed={assistantId}
                assetId={assistant?.avatarAssetId}
                size={42}
              />
              <div className="min-w-0 flex-1">
                <SheetTitle className="truncate">
                  {assistant?.name ?? t('chat.assistant')}
                </SheetTitle>
                <SheetDescription className="truncate font-mono text-[12px]">
                  {assistant?.modelName || '—'}
                </SheetDescription>
              </div>
            </div>
          </SheetHeader>

          <div className="flex-1 space-y-5 overflow-y-auto px-6 py-4">
            {assistant?.bio ? (
              <div>
                <p className="mb-1.5 text-[11.5px] font-semibold tracking-wider text-muted-foreground uppercase">
                  {t('assistant.description')}
                </p>
                <p className="text-[13px] leading-relaxed text-foreground">{assistant.bio}</p>
              </div>
            ) : null}

            {assistant ? (
              <div className="flex flex-wrap gap-1.5">
                {assistant.modelName ? (
                  <Badge variant="secondary" className="font-mono text-[11px]">
                    {assistant.modelName}
                  </Badge>
                ) : null}
                {assistant.pinned ? <Badge variant="secondary">{t('chats.pin')}</Badge> : null}
              </div>
            ) : null}

            <div className="space-y-1">
              <p className="mb-2 text-[11.5px] font-semibold tracking-wider text-muted-foreground uppercase">
                {t('assistant.details')}
              </p>
              {(
                [
                  {
                    icon: Pencil,
                    label: t('assistant.edit'),
                    onClick: () => {
                      setInspectorOpen(false);
                      navigate(`/assistant/${assistantId}/edit`);
                    },
                  },
                  {
                    icon: Brain,
                    label: t('assistant.memory'),
                    onClick: () => {
                      setInspectorOpen(false);
                      navigate(`/assistant/${assistantId}/memory`);
                    },
                  },
                  {
                    icon: CalendarClock,
                    label: t('tabs.schedules'),
                    onClick: () => {
                      setInspectorOpen(false);
                      navigate(`/assistant/${assistantId}/schedules`);
                    },
                  },
                  {
                    icon: Webhook,
                    label: t('webhook.title'),
                    onClick: () => {
                      setInspectorOpen(false);
                      navigate(`/assistant/${assistantId}/webhooks`);
                    },
                  },
                  {
                    icon: Globe,
                    label: t('assistant.browser'),
                    onClick: () => {
                      setInspectorOpen(false);
                      handleOpenBrowser(assistantId);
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
          </div>
        </SheetContent>
      </Sheet>

      <ZoomableLightbox uri={previewUrl} onClose={() => setPreviewUrl(null)} />
    </div>
  );
}

export function ChatRoomPage() {
  const { id: assistantId } = useParams<{ id: string }>();
  if (!assistantId) return null;
  return <ChatRoomInner key={assistantId} assistantId={assistantId} />;
}
