import {
  computeBubbleImageFrame,
  concentric,
  formatMessagePreview,
  isSafeHttpUrl,
  Radii,
  type Message,
  type MessagePart,
} from '@yuki/core';
import {
  Check,
  Copy,
  Globe,
  Loader2,
  MoreHorizontal,
  RefreshCw,
  Reply,
  Trash2,
} from 'lucide-react';
import { memo, useCallback, useEffect, useMemo, useState } from 'react';
import {
  fetchSignedMediaUrl,
  getCachedSignedMediaUrl,
  invalidateSignedMediaUrl,
  yukiApi,
} from '@/adapters/api.ts';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { Button } from '@/components/ui/button.tsx';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu.tsx';
import { MarkdownContent } from '@/features/chats/markdown-content.tsx';
import { cn } from '@/lib/cn.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const MEDIA_INSET = 4;
const MEDIA_INNER_RADIUS = concentric(Radii.bubble, MEDIA_INSET);
const FILE_CHIP_RADIUS = concentric(Radii.bubble, 10);

function RemoteImageBubble({
  assetId,
  width,
  height,
  onPreview,
}: {
  assetId: string;
  width?: number;
  height?: number;
  onPreview: (url: string) => void;
}) {
  const { t } = useAppTranslation();
  const frameSize = useMemo(() => computeBubbleImageFrame(width, height), [width, height]);
  const [urls, setUrls] = useState<{ url: string; thumb: string } | null>(() => {
    const c = getCachedSignedMediaUrl(assetId);
    return c ? { url: c.url, thumb: c.thumb } : null;
  });
  const [loadFailed, setLoadFailed] = useState(false);
  const [reloading, setReloading] = useState(false);

  const load = useCallback(
    (force = false) => {
      setReloading(true);
      setLoadFailed(false);
      if (force) invalidateSignedMediaUrl(assetId);
      fetchSignedMediaUrl(assetId, force)
        .then((res) => setUrls({ url: res.url, thumb: res.thumb }))
        .catch(() => setLoadFailed(true))
        .finally(() => setReloading(false));
    },
    [assetId],
  );

  useEffect(() => {
    if (urls || loadFailed) return;
    let active = true;
    fetchSignedMediaUrl(assetId)
      .then((res) => {
        if (active) setUrls({ url: res.url, thumb: res.thumb });
      })
      .catch(() => {
        if (active) setLoadFailed(true);
      });
    return () => {
      active = false;
    };
  }, [assetId, urls, loadFailed]);

  if (loadFailed) {
    return (
      <button
        type="button"
        onClick={() => load(true)}
        className="flex flex-col items-center justify-center gap-1.5 border-0 bg-(--fill-2) transition-colors hover:bg-(--fill-3)"
        style={{
          width: frameSize.width,
          height: frameSize.height,
          borderRadius: MEDIA_INNER_RADIUS,
        }}
      >
        {reloading ? (
          <Loader2 className="size-5 animate-spin text-(--accent)" aria-hidden="true" />
        ) : (
          <>
            <RefreshCw className="size-4.5 text-muted-foreground" />
            <span className="text-[11.5px] text-muted-foreground">{t('chat.imageRetry')}</span>
          </>
        )}
      </button>
    );
  }

  if (!urls) {
    return (
      <div
        className="flex items-center justify-center bg-(--fill-2)"
        style={{
          width: frameSize.width,
          height: frameSize.height,
          borderRadius: MEDIA_INNER_RADIUS,
        }}
      >
        <AppIcon name="image" size={24} color="var(--text-tertiary)" />
      </div>
    );
  }

  return (
    <button
      type="button"
      onClick={() => onPreview(urls.url)}
      className="block overflow-hidden border-0 bg-transparent p-0 transition-opacity hover:opacity-95"
      style={{ borderRadius: MEDIA_INNER_RADIUS }}
    >
      <img
        src={urls.thumb}
        alt=""
        onError={() => load(true)}
        className="block object-cover"
        style={{ width: frameSize.width, height: frameSize.height }}
      />
    </button>
  );
}

function RemoteFileChip({
  part,
  isMine,
  onNotify,
}: {
  part: MessagePart;
  isMine: boolean;
  onNotify?: (msg: string) => void;
}) {
  const { t } = useAppTranslation();
  const [opening, setOpening] = useState(false);

  const handleOpen = async () => {
    if (!part.assetId || opening) return;
    setOpening(true);
    try {
      const res = await fetchSignedMediaUrl(part.assetId, true);
      window.open(res.url, '_blank', 'noopener,noreferrer');
    } catch {
      onNotify?.(t('error.requestFailed'));
    } finally {
      setOpening(false);
    }
  };

  return (
    <button
      type="button"
      onClick={() => void handleOpen()}
      className="flex max-w-[260px] items-center gap-2 border-0 px-3 py-2 text-left transition-opacity hover:opacity-90"
      style={{
        borderRadius: FILE_CHIP_RADIUS,
        backgroundColor: isMine ? 'rgba(255,255,255,0.18)' : 'var(--fill-2)',
      }}
    >
      {opening ? (
        <Loader2 className="size-4 shrink-0 animate-spin" aria-hidden="true" />
      ) : (
        <AppIcon
          name="document"
          size={16}
          color={isMine ? '#FFFFFF' : 'var(--accent)'}
        />
      )}
      <span
        className="min-w-0 flex-1 truncate text-[12.5px] font-medium"
        style={{ color: isMine ? '#FFFFFF' : 'var(--label)' }}
      >
        {part.filename || t('chat.file')}
      </span>
    </button>
  );
}

interface MessageBubbleProps {
  message: Message;
  assistantName?: string;
  replyToMessage?: Message | null;
  prevSameSender?: boolean;
  nextSameSender?: boolean;
  timestampLabel?: string;
  highlighted?: boolean;
  onPreviewImage: (url: string) => void;
  onRetry?: (optimisticId: string) => void;
  onDiscardFailed?: (optimisticId: string) => void;
  onQuickReply?: (msg: Message) => void;
  onJumpToQuote?: (seq: number) => void;
  onOpenBrowser?: (assistantId?: string) => void;
  onNotify?: (msg: string) => void;
}

export const MessageBubble = memo(function MessageBubble({
  message,
  assistantName,
  replyToMessage,
  prevSameSender = false,
  nextSameSender = false,
  timestampLabel,
  highlighted = false,
  onPreviewImage,
  onRetry,
  onDiscardFailed,
  onQuickReply,
  onJumpToQuote,
  onOpenBrowser,
  onNotify,
}: MessageBubbleProps) {
  const { t } = useAppTranslation();
  const isMine = message.role === 'user';
  const browserTakeover = (message.parts ?? []).find((p) => p.type === 'browser_takeover');
  const [takeoverStatus, setTakeoverStatus] = useState<string>(browserTakeover?.status || 'pending');
  const [takeoverBusy, setTakeoverBusy] = useState(false);
  const [justCopied, setJustCopied] = useState(false);

  if (message.parts?.some((p) => p.type === 'context_boundary')) {
    return null;
  }
  if (message.role === 'system_event') {
    const notice = message.contentText?.trim();
    if (!notice) return null;
    return (
      <div className="my-3 flex justify-center px-4">
        <span className="rounded-full bg-(--fill-2) px-3 py-1 text-[11.5px] font-medium text-muted-foreground">
          {notice}
        </span>
      </div>
    );
  }

  const imageParts = (message.parts ?? []).filter((p) => p.type === 'image' && p.assetId);
  const fileParts = (message.parts ?? []).filter((p) => p.type === 'file' && p.assetId);
  const browserEntry = (message.parts ?? []).find((p) => p.type === 'browser_entry');
  const webSourcesPart = (message.parts ?? []).find((p) => p.type === 'web_sources');
  const webSources = Array.isArray(webSourcesPart?.data)
    ? (webSourcesPart.data as { title?: string; url?: string }[]).filter(
        (s) => s?.url && isSafeHttpUrl(s.url),
      )
    : [];

  const hasText = Boolean(message.contentText?.trim());
  const isPureImage =
    !hasText &&
    imageParts.length > 0 &&
    fileParts.length === 0 &&
    !replyToMessage &&
    !browserEntry &&
    webSources.length === 0;

  const bubbleRadii = isMine
    ? {
        borderTopLeftRadius: Radii.bubble,
        borderBottomLeftRadius: Radii.bubble,
        borderTopRightRadius: prevSameSender ? 6 : Radii.bubble,
        borderBottomRightRadius: nextSameSender ? 6 : Radii.bubble,
      }
    : {
        borderTopRightRadius: Radii.bubble,
        borderBottomRightRadius: Radii.bubble,
        borderTopLeftRadius: prevSameSender ? 6 : Radii.bubble,
        borderBottomLeftRadius: nextSameSender ? 6 : Radii.bubble,
      };

  const handleCopy = () => {
    if (!message.contentText?.trim()) return;
    void navigator.clipboard?.writeText(message.contentText).then(() => {
      setJustCopied(true);
      setTimeout(() => setJustCopied(false), 1400);
      onNotify?.(t('chat.copied'));
    });
  };

  const hasDropdownActions =
    (!message._optimistic && Boolean(onQuickReply)) ||
    hasText ||
    (message._failed && Boolean(onRetry || onDiscardFailed));

  return (
    <div
      data-seq={message.seq > 0 ? Math.floor(message.seq) : undefined}
      className={cn(
        'group flex flex-col px-4 transition-colors duration-300',
        prevSameSender ? 'mt-[3px]' : 'mt-3',
        highlighted ? 'rounded-2xl bg-(--accent-soft) py-1' : '',
      )}
    >
      {timestampLabel ? (
        <div className="my-2.5 flex justify-center">
          <span className="tabular-nums text-[11.5px] font-medium text-(--label-3)">
            {timestampLabel}
          </span>
        </div>
      ) : null}

      <div className={cn('flex items-end gap-1.5', isMine ? 'flex-row-reverse' : 'flex-row')}>
        {/* Bubble */}
        <div
          className={cn(
            'max-w-[78%] overflow-hidden',
            isPureImage ? 'p-1' : 'px-3.5 py-2.5',
            message._optimistic && !message._failed ? 'opacity-75' : '',
          )}
          style={{
            ...bubbleRadii,
            backgroundColor: isMine ? 'var(--bubble-mine-bg)' : 'var(--bubble-peer-bg)',
            color: isMine ? 'var(--bubble-mine-text)' : 'var(--bubble-peer-text)',
          }}
        >
          {/* Quoted reply preview */}
          {replyToMessage ? (
            <button
              type="button"
              onClick={() => {
                if (replyToMessage.seq > 0) onJumpToQuote?.(Math.floor(replyToMessage.seq));
              }}
              className="mb-2 flex w-full items-stretch gap-2 rounded-[10px] border-0 px-2.5 py-1.5 text-left transition-opacity hover:opacity-90"
              style={{
                backgroundColor: isMine ? 'rgba(255,255,255,0.16)' : 'var(--fill-2)',
              }}
            >
              <span
                className="w-[3px] shrink-0 rounded-full"
                style={{ backgroundColor: isMine ? '#FFFFFF' : 'var(--accent)' }}
              />
              <div className="min-w-0 flex-1">
                <p
                  className="truncate text-[11.5px] font-semibold"
                  style={{ color: isMine ? 'rgba(255,255,255,0.92)' : 'var(--accent)' }}
                >
                  {replyToMessage.role === 'user'
                    ? t('chat.me')
                    : assistantName || t('chat.assistant')}
                </p>
                <p
                  className="truncate text-[11.5px]"
                  style={{
                    color: isMine ? 'rgba(255,255,255,0.82)' : 'var(--label-2)',
                  }}
                >
                  {formatMessagePreview(replyToMessage, t)}
                </p>
              </div>
            </button>
          ) : null}

          {/* Images */}
          {imageParts.length > 0 ? (
            <div className={cn('flex flex-wrap gap-1.5', hasText ? 'mb-2' : '')}>
              {imageParts.map((part, idx) => (
                <RemoteImageBubble
                  key={`${part.assetId}-${idx}`}
                  assetId={part.assetId!}
                  width={part.width}
                  height={part.height}
                  onPreview={onPreviewImage}
                />
              ))}
            </div>
          ) : null}

          {/* Files */}
          {fileParts.length > 0 ? (
            <div className={cn('flex flex-col gap-1.5', hasText ? 'mb-2' : '')}>
              {fileParts.map((part, idx) => (
                <RemoteFileChip
                  key={`${part.assetId}-${idx}`}
                  part={part}
                  isMine={isMine}
                  onNotify={onNotify}
                />
              ))}
            </div>
          ) : null}

          {/* Markdown / Text */}
          {hasText ? <MarkdownContent text={message.contentText} isMine={isMine} /> : null}

          {/* Browser Entry interactive card */}
          {browserEntry ? (
            <button
              type="button"
              onClick={() => onOpenBrowser?.(message.assistantId)}
              className="mt-2 flex w-full items-center gap-2.5 rounded-[10px] border-0 px-3 py-2 text-left transition-opacity hover:opacity-90"
              style={{
                backgroundColor: isMine ? 'rgba(255,255,255,0.18)' : 'var(--accent-soft)',
              }}
            >
              <AppIcon name="browser" size={16} color={isMine ? '#FFFFFF' : 'var(--accent)'} />
              <span
                className="flex-1 text-[12.5px] font-medium"
                style={{ color: isMine ? '#FFFFFF' : 'var(--accent)' }}
              >
                {browserEntry.label || t('assistant.browser')}
              </span>
              <AppIcon
                name="chevron-right"
                size={15}
                color={isMine ? '#FFFFFF' : 'var(--accent)'}
              />
            </button>
          ) : null}

          {/* Browser Takeover interactive card */}
          {browserTakeover?.takeoverId ? (
            <div className="mt-2 rounded-[12px] bg-(--fill-2) p-3">
              <div className="flex items-center gap-2">
                <AppIcon name="browser" size={16} color="var(--accent)" />
                <span className="text-[12.5px] font-semibold text-foreground">
                  {browserTakeover.reason || t('browser.takeoverTitle')}
                </span>
              </div>
              {browserTakeover.instructions ? (
                <p className="mt-1 mb-0 text-[12px] text-muted-foreground">
                  {browserTakeover.instructions}
                </p>
              ) : null}
              {takeoverStatus === 'pending' ? (
                <div className="mt-2.5 flex flex-wrap items-center gap-2">
                  <Button
                    type="button"
                    size="sm"
                    variant="secondary"
                    onClick={() => onOpenBrowser?.(message.assistantId)}
                  >
                    {t('browser.takeoverOpen')}
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    disabled={takeoverBusy}
                    onClick={() => {
                      if (!browserTakeover.takeoverId || takeoverBusy) return;
                      setTakeoverBusy(true);
                      void yukiApi
                        .resolveBrowserTakeover(
                          message.assistantId,
                          browserTakeover.takeoverId,
                          'completed',
                        )
                        .then(() => {
                          setTakeoverStatus('completed');
                          onNotify?.(t('browser.takeoverCompleted'));
                        })
                        .catch(() => onNotify?.(t('common.actionFailed')))
                        .finally(() => setTakeoverBusy(false));
                    }}
                  >
                    {t('browser.takeoverComplete')}
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="ghost"
                    disabled={takeoverBusy}
                    onClick={() => {
                      if (!browserTakeover.takeoverId || takeoverBusy) return;
                      setTakeoverBusy(true);
                      void yukiApi
                        .resolveBrowserTakeover(
                          message.assistantId,
                          browserTakeover.takeoverId,
                          'cancelled',
                        )
                        .then(() => {
                          setTakeoverStatus('cancelled');
                          onNotify?.(t('browser.takeoverCancelled'));
                        })
                        .catch(() => onNotify?.(t('common.actionFailed')))
                        .finally(() => setTakeoverBusy(false));
                    }}
                  >
                    {t('browser.takeoverCancel')}
                  </Button>
                </div>
              ) : (
                <p className="mt-2 mb-0 text-[11.5px] font-medium text-(--label-3)">
                  {takeoverStatus === 'completed'
                    ? t('browser.takeoverCompleted')
                    : t('browser.takeoverCancelled')}
                </p>
              )}
            </div>
          ) : null}

          {/* Web sources */}
          {webSources.length > 0 ? (
            <div className="mt-2 flex flex-wrap gap-1.5">
              {webSources.slice(0, 6).map((src, idx) => (
                <a
                  key={idx}
                  href={src.url}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="inline-flex max-w-[200px] items-center gap-1 rounded-full px-2.5 py-0.5 text-[11.5px] font-medium no-underline transition-opacity hover:opacity-85"
                  style={{
                    backgroundColor: isMine ? 'rgba(255,255,255,0.18)' : 'var(--fill-2)',
                    color: isMine ? '#FFFFFF' : 'var(--accent)',
                  }}
                >
                  <Globe className="size-3 shrink-0" />
                  <span className="truncate">{src.title || src.url}</span>
                </a>
              ))}
            </div>
          ) : null}
        </div>

        {/* Failed retry indicator */}
        {message._failed && onRetry ? (
          <button
            type="button"
            onClick={() => onRetry(message.id)}
            aria-label={t('chat.resend')}
            title={t('chat.resend')}
            className="flex size-7 shrink-0 items-center justify-center rounded-full border-0 bg-(--danger-fill) text-white transition-opacity hover:opacity-90"
          >
            <RefreshCw className="size-3.5" />
          </button>
        ) : null}

        {/* Quick actions: revealed on hover/focus on pointer devices */}
        <div className="yuki-hover-reveal flex shrink-0 items-center gap-0.5">
          {!message._optimistic && onQuickReply ? (
            <Button
              type="button"
              variant="ghost"
              size="icon-xs"
              onClick={() => onQuickReply(message)}
              aria-label={t('chat.reply')}
              title={t('chat.reply')}
              className="text-(--label-3) hover:text-foreground"
            >
              <Reply className="size-3.5" />
            </Button>
          ) : null}
          {hasText ? (
            <Button
              type="button"
              variant="ghost"
              size="icon-xs"
              onClick={handleCopy}
              aria-label={t('chat.copyText')}
              title={t('chat.copyText')}
              className="text-(--label-3) hover:text-foreground"
            >
              {justCopied ? <Check className="size-3.5 text-(--status-success-fg)" /> : <Copy className="size-3.5" />}
            </Button>
          ) : null}
          {hasDropdownActions ? (
            <DropdownMenu>
              <DropdownMenuTrigger
                render={
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-xs"
                    aria-label={t('chat.moreActions')}
                    className="text-(--label-3) hover:text-foreground"
                  />
                }
              >
                <MoreHorizontal className="size-3.5" />
              </DropdownMenuTrigger>
              <DropdownMenuContent align={isMine ? 'end' : 'start'} className="w-40">
                {!message._optimistic && onQuickReply ? (
                  <DropdownMenuItem onClick={() => onQuickReply(message)}>
                    <Reply className="size-3.5" />
                    {t('chat.reply')}
                  </DropdownMenuItem>
                ) : null}
                {hasText ? (
                  <DropdownMenuItem onClick={handleCopy}>
                    <Copy className="size-3.5" />
                    {t('chat.copyText')}
                  </DropdownMenuItem>
                ) : null}
                {message._failed && onRetry ? (
                  <>
                    <DropdownMenuSeparator />
                    <DropdownMenuItem onClick={() => onRetry(message.id)}>
                      <RefreshCw className="size-3.5" />
                      {t('chat.resend')}
                    </DropdownMenuItem>
                  </>
                ) : null}
                {message._failed && onDiscardFailed ? (
                  <DropdownMenuItem
                    variant="destructive"
                    onClick={() => onDiscardFailed(message.id)}
                  >
                    <Trash2 className="size-3.5" />
                    {t('common.delete')}
                  </DropdownMenuItem>
                ) : null}
              </DropdownMenuContent>
            </DropdownMenu>
          ) : null}
        </div>
      </div>
    </div>
  );
});
