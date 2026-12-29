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
import { useIsRegularWidth } from '@/layouts/shell-utils.ts';
import { useChat } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const QUICK_STARTERS = [
  'chat.suggestIntro',
  'chat.suggestNews',
  'chat.suggestReminder',
] as const;

function ZoomableLightbox({ uri, onClose }: { uri: string | null; onClose: () => void }) {
  const { t } = useAppTranslation();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const [zoomState, setZoomState] = useState<{ uri: string | null; scale: number }>({
    uri: null,
    scale: 1,
  });
  const zoom = zoomState.uri === uri ? zoomState.scale : 1;

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (uri) {
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [uri]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    const onCancel = (e: Event) => {
      e.preventDefault();
      onClose();
    };
    dialog.addEventListener('cancel', onCancel);
    return () => dialog.removeEventListener('cancel', onCancel);
  }, [onClose]);

  const toggleZoom = () => {
    setZoomState({ uri, scale: zoom > 1 ? 1 : 2 });
  };

  return (
    <dialog
      ref={dialogRef}
      aria-label={t('chat.imagePreview')}
      onClick={(e) => {
        if (e.target === dialogRef.current) onClose();
      }}
      className="yuki-lightbox-dialog"
    >
      {uri ? (
        <div
          className="relative flex h-full w-full items-center justify-center"
          onClick={onClose}
        >
          <div
            className="absolute inset-x-4 top-3 z-10 flex items-center justify-between"
            onClick={(e) => e.stopPropagation()}
          >
            <button
              type="button"
              onClick={onClose}
              aria-label={t('common.close')}
              className="yuki-pressable yuki-touch-target flex size-10 items-center justify-center rounded-full border-0 bg-white/16 text-white"
            >
              <AppIcon name="close" size={20} color="#FFFFFF" />
            </button>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={toggleZoom}
                aria-label={zoom > 1 ? t('browser.resetZoom') : t('browser.expandToolbar')}
                className="yuki-pressable yuki-touch-target flex size-10 items-center justify-center rounded-full border-0 bg-white/16 text-white"
              >
                <AppIcon name={zoom > 1 ? 'contract' : 'expand'} size={18} color="#FFFFFF" />
              </button>
              <a
                href={uri}
                target="_blank"
                rel="noopener noreferrer"
                aria-label={t('chat.saveImage')}
                className="yuki-pressable yuki-touch-target flex size-10 items-center justify-center rounded-full bg-white/16 text-white"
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
              toggleZoom();
            }}
            className="max-h-[84dvh] max-w-[92dvw] cursor-zoom-in object-contain transition-transform duration-200"
            style={{ transform: `scale(${zoom})` }}
          />
        </div>
      ) : null}
    </dialog>
  );
}

/**
 * 1:1 Web mirror of frontend/app/src/app/chat/[id].tsx:
 * Floating glass top pills + scroll-edge fades, dynamic ResizeObserver padding so overlays never cover messages,
 * in-chat search pill, welcome starters, native <dialog> lightbox & action sheet, floating GlassComposer.
 */
function ChatRoomInner({ assistantId }: { assistantId: string }) {
  const { t, locale } = useAppTranslation();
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
  const [topPadPx, setTopPadPx] = useState(74);
  const [bottomPadPx, setBottomPadPx] = useState(112);

  const topOverlayRef = useRef<HTMLDivElement>(null);
  const bottomOverlayRef = useRef<HTMLDivElement>(null);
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

  // Measure real floating header & composer heights so timeline content is never obscured
  useEffect(() => {
    if (typeof ResizeObserver === 'undefined') return;
    const obs = new ResizeObserver(() => {
      const topH = topOverlayRef.current?.getBoundingClientRect().height ?? 74;
      const bottomH = bottomOverlayRef.current?.getBoundingClientRect().height ?? 112;
      setTopPadPx(Math.ceil(topH) + 8);
      setBottomPadPx(Math.ceil(bottomH) + 12);
    });
    if (topOverlayRef.current) obs.observe(topOverlayRef.current);
    if (bottomOverlayRef.current) obs.observe(bottomOverlayRef.current);
    return () => obs.disconnect();
  }, [searchOpen]);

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

  // Active chat lifecycle & initial load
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

  // Auto-scroll when new messages arrive while pinned near bottom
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

  // In-chat search debounce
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
  const activeSearchIdx = activeSearchHits.length > 0 ? Math.min(searchIndex, activeSearchHits.length - 1) : 0;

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
  const subLabelColor =
    wsState === 'reconnecting'
      ? 'var(--warning)'
      : isRunning
        ? 'var(--accent)'
        : wsState === 'connected'
          ? 'var(--text-secondary)'
          : 'var(--text-tertiary)';

  return (
    <div className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--canvas-base)]">
      {/* Adaptive Top Bar: unified translucent desktop bar (>= 840px) vs floating Liquid Glass pills (< 840px) */}
      <div
        ref={topOverlayRef}
        className={
          isRegular
            ? 'pointer-events-none absolute inset-x-0 top-0 z-20 flex flex-col'
            : 'yuki-scroll-edge-top pointer-events-none absolute inset-x-0 top-0 z-20 flex flex-col gap-2 pt-[max(12px,env(safe-area-inset-top,12px))] pr-[max(14px,env(safe-area-inset-right,14px))] pb-3 pl-[max(14px,env(safe-area-inset-left,14px))]'
        }
      >
        <FloatingTopBar
          embedded
          withScrollEdge={false}
          left={
            !isRegular ? (
              <FloatingNavCircle onClick={() => navigate('/chats')} ariaLabel={t('common.back')} size={44}>
                <AppIcon name="back" size={20} color="var(--text-primary)" />
              </FloatingNavCircle>
            ) : null
          }
          center={
            isRegular ? (
              <button
                type="button"
                onClick={() => navigate(`/assistant/${assistantId}`)}
                className="yuki-pressable flex max-w-[360px] min-w-0 items-center gap-2.5 rounded-[10px] border-0 bg-transparent px-2 py-1 text-left transition-colors hover:bg-[var(--fill-subtle)]"
              >
                <AvatarBadge
                  name={assistant?.name ?? t('chat.assistant')}
                  seed={assistantId}
                  assetId={assistant?.avatarAssetId}
                  size={30}
                />
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-2">
                    <span className="truncate text-[14.5px] leading-tight font-semibold text-[var(--text-primary)]">
                      {assistant?.name ?? t('chat.newConversation')}
                    </span>
                    <span className="flex shrink-0 items-center gap-1 text-[12px] leading-tight" style={{ color: subLabelColor, fontWeight: isRunning ? 600 : 500 }}>
                      {isRunning || wsState === 'reconnecting' ? (
                        <span
                          className="yuki-live-dot size-1.5 shrink-0 rounded-full"
                          style={{ backgroundColor: subLabelColor }}
                        />
                      ) : null}
                      <span>{subLabel}</span>
                    </span>
                  </div>
                </div>
              </button>
            ) : (
              <button
                type="button"
                onClick={() => navigate(`/assistant/${assistantId}`)}
                className="yuki-pressable yuki-glass-island flex w-full max-w-[min(260px,100%)] min-w-0 items-center gap-2 rounded-full border-0 py-1.5 pr-3.5 pl-1.5 text-left"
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
                  <div className="flex min-w-0 items-center gap-1.5">
                    {isRunning || wsState === 'reconnecting' ? (
                      <span
                        className="yuki-live-dot size-1.5 shrink-0 rounded-full"
                        style={{ backgroundColor: subLabelColor }}
                      />
                    ) : null}
                    <p
                      className="min-w-0 flex-1 truncate text-[11.5px] leading-tight"
                      style={{
                        color: subLabelColor,
                        fontWeight: isRunning ? 600 : 500,
                      }}
                    >
                      {subLabel}
                    </p>
                  </div>
                </div>
              </button>
            )
          }
          right={
            <div className={isRegular ? 'flex items-center gap-1' : 'flex items-center gap-2'}>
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
                ariaLabel={searchOpen ? t('common.close') : t('chats.search')}
                size={44}
              >
                <AppIcon
                  name={searchOpen ? 'close' : 'search'}
                  size={18}
                  color={searchOpen ? 'var(--accent)' : 'var(--text-primary)'}
                />
              </FloatingNavCircle>

              <FloatingNavCircle
                onClick={() => navigate(`/assistant/${assistantId}/schedules`)}
                ariaLabel={t('schedule.title')}
                size={44}
              >
                <AppIcon name="clock" size={19} color="var(--text-primary)" />
              </FloatingNavCircle>
            </div>
          }
        />

        {/* In-chat Search Bar */}
        {searchOpen ? (
          isRegular ? (
            <div className="yuki-desktop-toolbar pointer-events-auto flex items-center justify-center px-4 py-2">
              <div className="yuki-input-shell yuki-field-ring flex h-[34px] w-full max-w-[520px] items-center gap-2 rounded-[10px] bg-[var(--fill-subtle)] px-3">
                <AppIcon name="search" size={15} color="var(--text-tertiary)" />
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
                  className="h-full min-w-0 flex-1 border-0 bg-transparent text-[14px] text-[var(--text-primary)] placeholder:text-[var(--text-tertiary)] focus:outline-none"
                />
                {trimmedSearchQuery ? (
                  <span className="tabular-nums shrink-0 text-[12px] font-semibold text-[var(--text-secondary)]">
                    {activeSearchHits.length > 0
                      ? `${activeSearchIdx + 1}/${activeSearchHits.length}`
                      : t('chat.searchNoResults')}
                  </span>
                ) : null}
                {activeSearchHits.length > 1 ? (
                  <div className="flex items-center gap-0.5">
                    <button
                      type="button"
                      onClick={() => handleStepSearch(1)}
                      aria-label={t('chat.prevMatch')}
                      className="yuki-pressable flex size-7 items-center justify-center rounded-[7px] border-0 bg-transparent hover:bg-[var(--fill-subtle)]"
                    >
                      <AppIcon name="chevron-up" size={15} color="var(--text-primary)" />
                    </button>
                    <button
                      type="button"
                      onClick={() => handleStepSearch(-1)}
                      aria-label={t('chat.nextMatch')}
                      className="yuki-pressable flex size-7 items-center justify-center rounded-[7px] border-0 bg-transparent hover:bg-[var(--fill-subtle)]"
                    >
                      <AppIcon name="chevron-down" size={15} color="var(--text-primary)" />
                    </button>
                  </div>
                ) : null}
              </div>
            </div>
          ) : (
            <div className="pointer-events-auto mx-auto w-full max-w-[520px]">
              <LiquidGlassSurface
                variant="island"
                radius={Radii.pill}
                floating
                className="yuki-input-shell yuki-field-ring flex h-[40px] items-center gap-2 px-3.5"
              >
                <AppIcon name="search" size={16} color="var(--text-tertiary)" />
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
                  className="h-full min-w-0 flex-1 border-0 bg-transparent text-[14.5px] text-[var(--text-primary)] placeholder:text-[var(--text-tertiary)] focus:outline-none"
                />
                {trimmedSearchQuery ? (
                  <span className="tabular-nums shrink-0 text-[12px] font-semibold text-[var(--text-secondary)]">
                    {activeSearchHits.length > 0
                      ? `${activeSearchIdx + 1}/${activeSearchHits.length}`
                      : t('chat.searchNoResults')}
                  </span>
                ) : null}
                {activeSearchHits.length > 1 ? (
                  <div className="flex items-center gap-0.5">
                    <button
                      type="button"
                      onClick={() => handleStepSearch(1)}
                      aria-label={t('chat.prevMatch')}
                      className="yuki-pressable flex size-8 items-center justify-center rounded-full border-0 bg-transparent hover:bg-[var(--fill-subtle)]"
                    >
                      <AppIcon name="chevron-up" size={16} color="var(--text-primary)" />
                    </button>
                    <button
                      type="button"
                      onClick={() => handleStepSearch(-1)}
                      aria-label={t('chat.nextMatch')}
                      className="yuki-pressable flex size-8 items-center justify-center rounded-full border-0 bg-transparent hover:bg-[var(--fill-subtle)]"
                    >
                      <AppIcon name="chevron-down" size={16} color="var(--text-primary)" />
                    </button>
                  </div>
                ) : null}
              </LiquidGlassSurface>
            </div>
          )
        ) : null}
      </div>

      {/* Scrollable Timeline with dynamically measured overlay padding & scroll-padding (WCAG 2.4.11) */}
      <div
        ref={scrollerRef}
        onScroll={handleScroll}
        className="yuki-scroll min-h-0 flex-1 overflow-y-auto"
        style={{
          paddingTop: topPadPx,
          paddingBottom: bottomPadPx,
          scrollPaddingTop: topPadPx,
          scrollPaddingBottom: bottomPadPx,
        }}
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
              <h1 className="mt-1 text-[22px] font-bold text-[var(--text-primary)]">
                {assistant?.name ?? t('chat.newConversation')}
              </h1>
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
                  <Loader2 className="size-4 animate-spin text-[var(--text-tertiary)]" aria-hidden="true" />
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
                    onQuickReply={handleSetReplyTarget}
                    onJumpToQuote={(seq) => void jumpToMessageSeq(seq)}
                    onOpenActions={setActionTarget}
                    onOpenBrowser={(targetAid) => {
                      const idToOpen = targetAid || assistantId;
                      navigate(`/assistant/${idToOpen}/browser`);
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
                    await decideApproval(assistantId, approval.id, decision);
                  }}
                />
              ))}

              <div ref={bottomSentinelRef} className="h-2" />
            </div>
          )}
        </div>
      </div>

      {/* Bottom Floating Scroll-to-Bottom Button + Floating GlassComposer + Scroll-Edge Fade */}
      <div
        ref={bottomOverlayRef}
        className="yuki-scroll-edge-bottom pointer-events-none absolute inset-x-0 bottom-0 z-20 flex flex-col pt-5"
      >
        <div className="mx-auto w-full max-w-[780px]">
          {showScrollBottom ? (
            <div className="mb-2 flex justify-end pr-4">
              <div className="pointer-events-auto relative">
                <FloatingNavCircle
                  onClick={() => scrollToBottom(true)}
                  ariaLabel={t('chat.scrollToBottom')}
                  size={40}
                >
                  <AppIcon name="chevron-down" size={20} color="var(--text-primary)" />
                </FloatingNavCircle>
                {unreadWhileScrolled > 0 ? (
                  <span
                    className="tabular-nums absolute -top-1.5 -right-1 flex h-[18px] min-w-[18px] items-center justify-center rounded-full px-1 text-[10.5px] font-bold text-white"
                    style={{ backgroundColor: 'var(--accent-fill)' }}
                  >
                    {unreadWhileScrolled > 99 ? '99+' : unreadWhileScrolled}
                  </span>
                ) : null}
              </div>
            </div>
          ) : null}

          <div className="pointer-events-auto">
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

      {/* Message Actions Sheet */}
      <GlassModal
        visible={actionTarget !== null}
        onClose={() => setActionTarget(null)}
        position="bottom"
        ariaLabel={t('chat.moreActions')}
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

            {actionTarget._failed ? (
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

export function ChatRoomPage() {
  const { id: assistantId } = useParams<{ id: string }>();
  if (!assistantId) return null;
  return <ChatRoomInner key={assistantId} assistantId={assistantId} />;
}
