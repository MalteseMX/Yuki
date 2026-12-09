import { File as ExpoFile } from 'expo-file-system';
import { Image } from 'expo-image';
import * as Sharing from 'expo-sharing';
import * as WebBrowser from 'expo-web-browser';
import { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ActivityIndicator, Linking, Platform, Pressable, StyleSheet, View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, {
  FadeIn,
  FadeInDown,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { scheduleOnRN } from 'react-native-worklets';
import { MarkdownText, PlainLinkText } from '@/components/chat/markdown-text';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { yukiApi } from '@/lib/api/yuki';
import { formatMessagePreview } from '@/lib/formatters/chat';
import { hapticReject, hapticSegment } from '@/lib/haptics';
import { computeBubbleImageFrame } from '@/lib/media/image-layout';
import {
  downloadAndCacheMedia,
  getCachedMediaFile,
  getCachedMediaUri,
} from '@/lib/storage/media-cache';
import type { Message, MessagePart } from '@/lib/types/api';
import { SPRING_JELLY_PRESS } from '@/theme/motion';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii, Typography } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

const MEDIA_INSET = 4;
const MEDIA_INNER_RADIUS = concentric(Radii.bubble, MEDIA_INSET);
const FILE_CHIP_RADIUS = concentric(Radii.bubble, 10);
const MEDIA_URL_TTL_MS = 10 * 60 * 1000;
const MIN_MEDIA_URL_TTL_MS = 30 * 1000;

interface CachedMediaUrl {
  url: string;
  thumb?: string;
  expiresAtMs: number;
}

const mediaUrlCache = new Map<string, CachedMediaUrl>();
const mediaUrlInflight = new Map<string, Promise<CachedMediaUrl>>();

export function clearMediaUrlCache(): void {
  mediaUrlCache.clear();
  mediaUrlInflight.clear();
}

function getCachedMediaUrl(assetId: string): CachedMediaUrl | null {
  const cached = mediaUrlCache.get(assetId);
  if (!cached) return null;
  if (cached.expiresAtMs <= Date.now()) {
    mediaUrlCache.delete(assetId);
    return null;
  }
  return cached;
}

function invalidateMediaUrl(assetId: string): void {
  mediaUrlCache.delete(assetId);
}

async function fetchSignedMediaUrl(
  assetId: string,
  forceRefresh = false,
): Promise<CachedMediaUrl> {
  if (!forceRefresh) {
    const cached = getCachedMediaUrl(assetId);
    if (cached) return cached;
  } else {
    mediaUrlCache.delete(assetId);
  }

  const inflight = mediaUrlInflight.get(assetId);
  if (inflight && !forceRefresh) {
    return inflight;
  }

  const task = yukiApi
    .getMediaUrl(assetId)
    .then((res) => {
      const now = Date.now();
      const parsedExp = res.expires_at ? Date.parse(res.expires_at) : Number.NaN;
      const serverSafeExp = Number.isFinite(parsedExp) ? parsedExp - 60_000 : now + MEDIA_URL_TTL_MS;
      const expiresAtMs = Math.max(
        now + MIN_MEDIA_URL_TTL_MS,
        Math.min(now + MEDIA_URL_TTL_MS, serverSafeExp),
      );
      const entry: CachedMediaUrl = {
        url: res.url,
        thumb: res.thumbnail_url || res.url,
        expiresAtMs,
      };
      mediaUrlCache.set(assetId, entry);
      return entry;
    })
    .finally(() => {
      mediaUrlInflight.delete(assetId);
    });

  mediaUrlInflight.set(assetId, task);
  return task;
}

function getDiskBackedMediaUrl(assetId: string): CachedMediaUrl | null {
  const fullLocal = getCachedMediaUri(assetId, 'full');
  const thumbLocal = getCachedMediaUri(assetId, 'thumb');
  if (fullLocal || thumbLocal) {
    return {
      url: fullLocal ?? thumbLocal!,
      thumb: thumbLocal ?? fullLocal!,
      expiresAtMs: Number.MAX_SAFE_INTEGER,
    };
  }
  return getCachedMediaUrl(assetId);
}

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
  const { palette } = useAppTheme();
  const frameSize = useMemo(() => computeBubbleImageFrame(width, height), [width, height]);
  const [imageState, setImageState] = useState<{
    assetId: string;
    urls: CachedMediaUrl | null;
    loadFailed: boolean;
  }>(() => ({
    assetId,
    urls: getDiskBackedMediaUrl(assetId),
    loadFailed: false,
  }));
  const [reloading, setReloading] = useState(false);
  const retriedAssetRef = useRef<string | null>(null);
  const mountedRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const currentUrls =
    imageState.assetId === assetId ? imageState.urls : getDiskBackedMediaUrl(assetId);
  const loadFailed = imageState.assetId === assetId ? imageState.loadFailed : false;

  useEffect(() => {
    if (currentUrls || loadFailed) return;
    let active = true;
    fetchSignedMediaUrl(assetId)
      .then((entry) => {
        if (active) {
          setImageState({ assetId, urls: entry, loadFailed: false });
        }
        const remoteThumb = entry.thumb ?? entry.url;
        if (remoteThumb) {
          void downloadAndCacheMedia(assetId, 'thumb', remoteThumb).then((cachedFile) => {
            if (active && cachedFile) {
              setImageState((prev) =>
                prev.assetId === assetId
                  ? {
                      assetId,
                      urls: {
                        url: prev.urls?.url ?? entry.url,
                        thumb: cachedFile.uri,
                        expiresAtMs: Number.MAX_SAFE_INTEGER,
                      },
                      loadFailed: false,
                    }
                  : prev,
              );
            }
          });
        }
      })
      .catch(() => {
        if (active) {
          setImageState({ assetId, urls: null, loadFailed: true });
        }
      });
    return () => {
      active = false;
    };
  }, [assetId, currentUrls, loadFailed]);

  const handleImageError = useCallback(() => {
    if (retriedAssetRef.current === assetId) {
      setImageState((prev) => ({
        assetId,
        urls: prev.assetId === assetId ? prev.urls : null,
        loadFailed: true,
      }));
      return;
    }
    retriedAssetRef.current = assetId;
    invalidateMediaUrl(assetId);
    setReloading(true);
    fetchSignedMediaUrl(assetId, true)
      .then((entry) => {
        if (!mountedRef.current) return;
        setImageState({ assetId, urls: entry, loadFailed: false });
        if (entry.thumb ?? entry.url) {
          void downloadAndCacheMedia(assetId, 'thumb', entry.thumb ?? entry.url);
        }
      })
      .catch(() => {
        if (mountedRef.current) {
          setImageState({ assetId, urls: null, loadFailed: true });
        }
      })
      .finally(() => {
        if (mountedRef.current) setReloading(false);
      });
  }, [assetId]);

  const handleManualRetry = useCallback(() => {
    if (reloading) return;
    retriedAssetRef.current = null;
    setReloading(true);
    invalidateMediaUrl(assetId);
    fetchSignedMediaUrl(assetId, true)
      .then((entry) => {
        if (!mountedRef.current) return;
        setImageState({ assetId, urls: entry, loadFailed: false });
        if (entry.thumb ?? entry.url) {
          void downloadAndCacheMedia(assetId, 'thumb', entry.thumb ?? entry.url);
        }
      })
      .catch(() => {
        if (mountedRef.current) {
          setImageState({ assetId, urls: null, loadFailed: true });
        }
      })
      .finally(() => {
        if (mountedRef.current) setReloading(false);
      });
  }, [assetId, reloading]);

  const handleOpenPreview = useCallback(async () => {
    const localFull = getCachedMediaUri(assetId, 'full');
    if (localFull) {
      onPreview(localFull);
      return;
    }
    const cached = getCachedMediaUrl(assetId);
    if (cached && cached.url.startsWith('http')) {
      onPreview(cached.url);
      void downloadAndCacheMedia(assetId, 'full', cached.url);
      return;
    }
    try {
      const fresh = await fetchSignedMediaUrl(assetId, true);
      if (mountedRef.current) {
        setImageState({ assetId, urls: fresh, loadFailed: false });
      }
      onPreview(fresh.url);
      void downloadAndCacheMedia(assetId, 'full', fresh.url);
    } catch {
      const localThumb = getCachedMediaUri(assetId, 'thumb');
      if (localThumb) {
        onPreview(localThumb);
      } else if (currentUrls?.url) {
        onPreview(currentUrls.url);
      }
    }
  }, [assetId, onPreview, currentUrls]);

  if (loadFailed) {
    return (
      <JellyPressable onPress={handleManualRetry}>
        <View style={[styles.imagePlaceholder, frameSize, { backgroundColor: palette.fillSubtle }]}>
          {reloading ? (
            <ActivityIndicator size="small" color={palette.accent} />
          ) : (
            <>
              <AppIcon name="refresh" size={22} color={palette.textSecondary} />
              <Text style={[styles.imageRetryText, { color: palette.textSecondary }]}>
                {t('chat.imageRetry')}
              </Text>
            </>
          )}
        </View>
      </JellyPressable>
    );
  }

  if (!currentUrls) {
    return (
      <View style={[styles.imagePlaceholder, frameSize, { backgroundColor: palette.fillSubtle }]}>
        <AppIcon name="image" size={24} color={palette.textTertiary} />
      </View>
    );
  }

  return (
    <JellyPressable onPress={() => void handleOpenPreview()}>
      <Image
        source={{ uri: currentUrls.thumb ?? currentUrls.url }}
        style={[styles.bubbleImage, frameSize]}
        contentFit="cover"
        onError={handleImageError}
      />
    </JellyPressable>
  );
}

function FileAttachmentChip({
  part,
  isMine,
  onNotify,
}: {
  part: MessagePart;
  isMine: boolean;
  onNotify?: (msg: string) => void;
}) {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const [opening, setOpening] = useState(false);

  const handleOpen = async () => {
    if (opening) return;
    if (!part.asset_id) {
      hapticReject();
      onNotify?.(t('chat.attachmentUnavailable'));
      return;
    }

    setOpening(true);
    try {
      const assetId = part.asset_id;
      const filename = part.filename || t('chat.attachmentFile');
      const mimeType = part.mime_type?.trim() || undefined;

      if (Platform.OS === 'web') {
        const entry = await fetchSignedMediaUrl(assetId);
        await WebBrowser.openBrowserAsync(entry.url).catch(() => Linking.openURL(entry.url));
        return;
      }

      let downloaded: ExpoFile | null = getCachedMediaFile(assetId, 'file', filename);
      if (!downloaded) {
        try {
          const entry = await fetchSignedMediaUrl(assetId);
          downloaded = await downloadAndCacheMedia(assetId, 'file', entry.url, filename);
        } catch {
          downloaded = null;
        }
        if (!downloaded) {
          // 签名链接过期或首次拉取失败时强制刷新签名并重试一次
          invalidateMediaUrl(assetId);
          const fresh = await fetchSignedMediaUrl(assetId, true);
          downloaded = await downloadAndCacheMedia(assetId, 'file', fresh.url, filename);
        }
      }
      if (!downloaded) {
        throw new Error('attachment download failed');
      }

      const canPreview = await downloaded
        .canPreview(mimeType ? { mimeType } : undefined)
        .catch(() => false);
      if (canPreview) {
        try {
          await downloaded.preview({ title: filename, mimeType });
          return;
        } catch {
          // 系统打开失败时平滑回退至分享面板
        }
      }

      const canShare = await Sharing.isAvailableAsync().catch(() => false);
      if (canShare) {
        await Sharing.shareAsync(
          downloaded.uri,
          Platform.OS === 'android'
            ? { mimeType, dialogTitle: filename }
            : { dialogTitle: filename },
        );
        return;
      }

      hapticReject();
      onNotify?.(t('chat.fileUnsupported'));
    } catch {
      hapticReject();
      onNotify?.(t('chat.downloadFailed'));
    } finally {
      setOpening(false);
    }
  };

  return (
    <JellyPressable disabled={opening} onPress={() => void handleOpen()}>
      <View
        style={[
          styles.fileChip,
          {
            backgroundColor: isMine ? 'rgba(255,255,255,0.18)' : palette.fillSecondary,
          },
        ]}
      >
        {opening ? (
          <ActivityIndicator size="small" color={isMine ? '#FFFFFF' : palette.accent} />
        ) : (
          <AppIcon name="document" size={18} color={isMine ? '#FFFFFF' : palette.accent} />
        )}
        <View style={styles.fileMeta}>
          <Text
            numberOfLines={1}
            style={[styles.fileName, { color: isMine ? '#FFFFFF' : palette.text }]}
          >
            {part.filename || t('chat.attachmentFile')}
          </Text>
          {opening ? (
            <Text
              style={[
                styles.fileSub,
                { color: isMine ? 'rgba(255,255,255,0.78)' : palette.textSecondary },
              ]}
            >
              {t('chat.preparingFile')}
            </Text>
          ) : null}
        </View>
      </View>
    </JellyPressable>
  );
}

interface WebSourceItem {
  title?: string;
  url?: string;
}

interface DesktopEntryItem {
  label?: string;
}

function parseWebSources(part: MessagePart): WebSourceItem[] {
  if (!Array.isArray(part.data)) return [];
  return (part.data as WebSourceItem[]).filter((s) => Boolean(s?.url));
}

function parseDesktopEntry(parts: MessagePart[] | undefined): DesktopEntryItem | null {
  const part = (parts ?? []).find((p) => p.type === 'desktop_entry');
  if (!part) return null;
  if (part.data && typeof part.data === 'object' && !Array.isArray(part.data)) {
    const rawLabel = (part.data as { label?: unknown }).label;
    const label = typeof rawLabel === 'string' ? rawLabel.trim() : '';
    return { label: label || undefined };
  }
  return {};
}

interface MessageBubbleProps {
  message: Message;
  assistantName?: string;
  replyToMessage?: Message | null;
  prevSameSender: boolean;
  nextSameSender: boolean;
  timestampLabel?: string;
  animateEnter?: boolean;
  highlighted?: boolean;
  onPreviewImage: (url: string) => void;
  onRetry?: (id: string) => void;
  onQuickReply?: (message: Message) => void;
  onJumpToQuote?: (seq: number) => void;
  onOpenActions?: (message: Message) => void;
  onOpenDesktop?: (assistantId: string) => void;
  onNotify?: (msg: string) => void;
}

export const MessageBubble = memo(function MessageBubble({
  message,
  assistantName,
  replyToMessage,
  prevSameSender,
  nextSameSender,
  timestampLabel,
  animateEnter = false,
  highlighted = false,
  onPreviewImage,
  onRetry,
  onQuickReply,
  onJumpToQuote,
  onOpenActions,
  onOpenDesktop,
  onNotify,
}: MessageBubbleProps) {
  const { t } = useAppTranslation();
  const { palette } = useAppTheme();
  const reducedMotion = useReducedMotion();
  const swipeX = useSharedValue(0);
  const swipeArmed = useSharedValue(false);

  const triggerQuickReply = useCallback(() => {
    if (!message._optimistic && onQuickReply) {
      onQuickReply(message);
    }
  }, [message, onQuickReply]);

  const fireSwipeTick = useCallback(() => {
    hapticSegment();
  }, []);

  const swipeGesture = useMemo(
    () =>
      Gesture.Pan()
        .enabled(Boolean(onQuickReply && !message._optimistic))
        .activeOffsetX(16)
        .failOffsetX(-10)
        .failOffsetY([-8, 8])
        .onUpdate((e) => {
          const clamped = Math.max(0, Math.min(56, e.translationX * 0.65));
          swipeX.set(clamped);
          if (clamped >= 36 && !swipeArmed.get()) {
            swipeArmed.set(true);
            scheduleOnRN(fireSwipeTick);
          } else if (clamped < 30 && swipeArmed.get()) {
            swipeArmed.set(false);
          }
        })
        .onEnd(() => {
          const shouldReply = swipeArmed.get();
          swipeArmed.set(false);
          swipeX.set(
            reducedMotion ? withTiming(0, { duration: 110 }) : withSpring(0, SPRING_JELLY_PRESS),
          );
          if (shouldReply) {
            scheduleOnRN(triggerQuickReply);
          }
        })
        .onFinalize((_, success) => {
          if (!success) {
            swipeArmed.set(false);
            swipeX.set(
              reducedMotion ? withTiming(0, { duration: 110 }) : withSpring(0, SPRING_JELLY_PRESS),
            );
          }
        }),
    [fireSwipeTick, message._optimistic, onQuickReply, reducedMotion, swipeArmed, swipeX, triggerQuickReply],
  );

  const swipeRowStyle = useAnimatedStyle(() => ({
    transform: [{ translateX: swipeX.value }],
  }));

  const swipeIconStyle = useAnimatedStyle(() => ({
    opacity: Math.min(1, swipeX.value / 34),
    transform: [{ scale: 0.7 + Math.min(0.3, (swipeX.value / 36) * 0.3) }],
  }));

  // 无限单流聊天：静默隐藏历史上下文边界项，仅展示真实系统提示文本
  if (message.parts?.some((p) => p.type === 'context_boundary')) {
    return null;
  }

  if (message.role === 'system_event') {
    const notice = message.content_text?.trim();
    if (!notice) return null;
    return (
      <View style={styles.boundaryRow}>
        <Text style={[styles.boundaryText, { color: palette.textTertiary }]}>{notice}</Text>
      </View>
    );
  }

  const isMine = message.role === 'user';
  const imageParts = (message.parts ?? []).filter((p) => p.type === 'image' && p.asset_id);
  const fileParts = (message.parts ?? []).filter((p) => p.type === 'file');
  const webSources = (message.parts ?? [])
    .filter((p) => p.type === 'web_sources')
    .flatMap(parseWebSources);
  const desktopEntry = !isMine ? parseDesktopEntry(message.parts) : null;

  const textBody = message.content_text?.trim() ?? '';
  const hasImages = imageParts.length > 0;
  const hasStatus = Boolean(message._failed || message._optimistic);
  const hasTextOrFiles =
    Boolean(textBody) ||
    fileParts.length > 0 ||
    Boolean(replyToMessage) ||
    Boolean(message.reply_to_seq) ||
    hasStatus;

  const cornerRadii = isMine
    ? {
        borderTopLeftRadius: Radii.bubble,
        borderBottomLeftRadius: Radii.bubble,
        borderTopRightRadius: prevSameSender ? 8 : Radii.bubble,
        borderBottomRightRadius: nextSameSender ? 8 : 6,
      }
    : {
        borderTopRightRadius: Radii.bubble,
        borderBottomRightRadius: Radii.bubble,
        borderTopLeftRadius: prevSameSender ? 8 : Radii.bubble,
        borderBottomLeftRadius: nextSameSender ? 8 : 6,
      };

  const innerContent = (
    <View style={styles.bubbleContent}>
      {imageParts.map((part, idx) => (
        <RemoteImageBubble
          key={`${part.asset_id}-${idx}`}
          assetId={part.asset_id!}
          width={part.width}
          height={part.height}
          onPreview={onPreviewImage}
        />
      ))}

      {hasTextOrFiles ? (
        <View style={hasImages ? styles.mediaTextPad : styles.textContent}>
          {replyToMessage || message.reply_to_seq ? (
            <Pressable
              disabled={!replyToMessage || !onJumpToQuote}
              onPress={() => {
                if (replyToMessage && onJumpToQuote) {
                  onJumpToQuote(replyToMessage.seq);
                }
              }}
              style={[
                styles.replyQuoteBox,
                {
                  backgroundColor: isMine
                    ? 'rgba(255,255,255,0.18)'
                    : palette.fillSecondary,
                },
              ]}
            >
              <View
                style={[
                  styles.replyBar,
                  { backgroundColor: isMine ? '#FFFFFF' : palette.accent },
                ]}
              />
              <View style={styles.replyQuoteMeta}>
                {replyToMessage ? (
                  <>
                    <Text
                      numberOfLines={1}
                      style={[
                        styles.replyQuoteAuthor,
                        { color: isMine ? '#FFFFFF' : palette.accent },
                      ]}
                    >
                      {replyToMessage.role === 'user' ? t('chat.me') : (assistantName ?? t('chat.assistant'))}
                    </Text>
                    <Text
                      numberOfLines={1}
                      style={[
                        styles.replyQuoteText,
                        { color: isMine ? 'rgba(255,255,255,0.82)' : palette.textSecondary },
                      ]}
                    >
                      {formatMessagePreview(replyToMessage, t)}
                    </Text>
                  </>
                ) : (
                  <Text
                    numberOfLines={1}
                    style={[
                      styles.replyQuoteText,
                      { color: isMine ? 'rgba(255,255,255,0.75)' : palette.textTertiary },
                    ]}
                  >
                    {t('chat.quotedUnavailable')}
                  </Text>
                )}
              </View>
            </Pressable>
          ) : null}

          {fileParts.map((part, idx) => (
            <FileAttachmentChip
              key={`${part.asset_id ?? part.filename}-${idx}`}
              part={part}
              isMine={isMine}
              onNotify={onNotify}
            />
          ))}

          {textBody ? (
            isMine ? (
              <PlainLinkText
                text={textBody}
                textColor={palette.bubbleMineText}
                linkColor="#FFFFFF"
              />
            ) : (
              <MarkdownText
                text={textBody}
                textColor={palette.bubblePeerText}
                onCopyCode={onNotify ? () => onNotify(t('chat.copiedCode')) : undefined}
              />
            )
          ) : null}

          {hasStatus ? (
            <Text
              style={[
                styles.statusText,
                {
                  color: isMine ? 'rgba(255,255,255,0.74)' : palette.textTertiary,
                },
              ]}
            >
              {message._failed ? t('chat.sendFailed') : t('chat.sending')}
            </Text>
          ) : null}
        </View>
      ) : null}
    </View>
  );

  return (
    <Animated.View
      entering={
        !animateEnter
          ? undefined
          : reducedMotion
            ? FadeIn.duration(140)
            : FadeInDown.springify().damping(14).stiffness(280).mass(0.7)
      }
      style={[
        styles.row,
        isMine ? styles.rowRight : styles.rowLeft,
        { marginTop: timestampLabel ? 16 : prevSameSender ? 3 : 10 },
        highlighted
          ? {
              backgroundColor: palette.accentSoft,
              borderRadius: Radii.control,
              paddingVertical: 4,
            }
          : null,
      ]}
    >
      {timestampLabel ? (
        <View style={styles.timestampRow}>
          <Text style={[styles.timestampText, { color: palette.textTertiary }]}>
            {timestampLabel}
          </Text>
        </View>
      ) : null}

      <GestureDetector gesture={swipeGesture}>
        <View style={[styles.swipeWrap, isMine ? styles.alignEnd : styles.alignStart]}>
          {onQuickReply && !message._optimistic ? (
            <Animated.View
              pointerEvents="none"
              style={[
                styles.swipeReplyBadge,
                { backgroundColor: palette.fillSubtle },
                swipeIconStyle,
              ]}
            >
              <AppIcon name="reply" size={15} color={palette.accent} />
            </Animated.View>
          ) : null}

          <Animated.View
            style={[
              styles.bubbleCol,
              isMine ? styles.alignEnd : styles.alignStart,
              swipeRowStyle,
            ]}
          >
            <View style={styles.bubbleLine}>
              {isMine && message._failed && onRetry ? (
                <JellyPressable compact onPress={() => onRetry(message.id)} style={styles.retryBtn}>
                  <AppIcon name="refresh" size={18} color={palette.danger} />
                </JellyPressable>
              ) : null}

              <JellyPressable
                onLongPress={onOpenActions ? () => onOpenActions(message) : undefined}
                haptic="light"
              >
                <View
                  style={[
                    hasImages ? styles.bubbleBoxMedia : styles.bubbleBox,
                    cornerRadii,
                    {
                      backgroundColor: isMine ? palette.bubbleMineBg : palette.bubblePeerBg,
                    },
                  ]}
                >
                  {innerContent}
                </View>
              </JellyPressable>
            </View>

            {desktopEntry || webSources.length > 0 ? (
              <View style={styles.sourcesWrap}>
                {desktopEntry && onOpenDesktop ? (
                  <JellyPressable
                    onPress={() => onOpenDesktop(message.assistant_id)}
                    accessibilityRole="button"
                    accessibilityLabel={desktopEntry.label || t('chat.openDesktop')}
                  >
                    <View
                      style={[
                        styles.sourceChip,
                        styles.desktopChip,
                        { backgroundColor: palette.accentSoft },
                      ]}
                    >
                      <AppIcon name="desktop" size={13} color={palette.accent} />
                      <Text
                        numberOfLines={1}
                        style={[
                          styles.sourceText,
                          styles.desktopChipText,
                          { color: palette.accent },
                        ]}
                      >
                        {desktopEntry.label || t('chat.openDesktop')}
                      </Text>
                      <AppIcon name="chevron-right" size={12} color={palette.accent} />
                    </View>
                  </JellyPressable>
                ) : null}

                {webSources.slice(0, 4).map((src, idx) => (
                  <JellyPressable
                    key={`${src.url}-${idx}`}
                    onPress={() => {
                      if (src.url) {
                        WebBrowser.openBrowserAsync(src.url).catch(() => undefined);
                      }
                    }}
                  >
                    <View
                      style={[
                        styles.sourceChip,
                        { backgroundColor: palette.cardSurface },
                      ]}
                    >
                      <AppIcon name="link" size={12} color={palette.accent} />
                      <Text
                        numberOfLines={1}
                        style={[styles.sourceText, { color: palette.textSecondary }]}
                      >
                        {src.title || src.url}
                      </Text>
                    </View>
                  </JellyPressable>
                ))}
              </View>
            ) : null}
          </Animated.View>
        </View>
      </GestureDetector>
    </Animated.View>
  );
});

const styles = StyleSheet.create({
  row: {
    width: '100%',
    paddingHorizontal: 14,
  },
  rowRight: {
    alignItems: 'flex-end',
  },
  rowLeft: {
    alignItems: 'flex-start',
  },
  bubbleCol: {
    maxWidth: '82%',
    gap: 6,
  },
  swipeWrap: {
    width: '100%',
    justifyContent: 'center',
  },
  swipeReplyBadge: {
    position: 'absolute',
    left: 2,
    width: 30,
    height: 30,
    borderRadius: 15,
    alignItems: 'center',
    justifyContent: 'center',
  },
  alignEnd: {
    alignItems: 'flex-end',
    alignSelf: 'flex-end',
  },
  alignStart: {
    alignItems: 'flex-start',
    alignSelf: 'flex-start',
  },
  bubbleLine: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
  },
  retryBtn: {
    padding: 4,
  },
  bubbleBox: {
    paddingHorizontal: 12,
    paddingVertical: 10,
  },
  bubbleBoxMedia: {
    padding: MEDIA_INSET,
  },
  bubbleContent: {
    gap: 6,
  },
  textContent: {
    gap: 6,
  },
  mediaTextPad: {
    gap: 6,
    paddingHorizontal: 8,
    paddingVertical: 6,
  },
  replyQuoteBox: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 8,
    paddingVertical: 6,
    borderRadius: FILE_CHIP_RADIUS,
  },
  replyBar: {
    width: 2.5,
    height: 28,
    borderRadius: 2,
  },
  replyQuoteMeta: {
    flex: 1,
    gap: 1,
  },
  replyQuoteAuthor: {
    fontSize: 11.5,
    fontWeight: '700',
  },
  replyQuoteText: {
    fontSize: 12,
  },
  statusText: {
    fontSize: 10.5,
    alignSelf: 'flex-end',
    marginTop: 1,
    ...Typography.tabular,
  },
  timestampRow: {
    alignSelf: 'center',
    marginBottom: 4,
  },
  timestampText: {
    fontSize: 11.5,
    fontWeight: '500',
    ...Typography.tabular,
  },
  bubbleImage: {
    width: 220,
    height: 170,
    borderRadius: MEDIA_INNER_RADIUS,
  },
  imagePlaceholder: {
    width: 220,
    height: 170,
    borderRadius: MEDIA_INNER_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
    paddingHorizontal: 14,
  },
  imageRetryText: {
    fontSize: 12,
    fontWeight: '500',
    textAlign: 'center',
  },
  fileChip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 10,
    paddingVertical: 8,
    borderRadius: FILE_CHIP_RADIUS,
  },
  fileMeta: {
    flexShrink: 1,
    gap: 1,
  },
  fileName: {
    fontSize: 13,
    fontWeight: '600',
    maxWidth: 180,
  },
  fileSub: {
    fontSize: 11,
    fontWeight: '500',
  },
  sourcesWrap: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 6,
    marginTop: 2,
  },
  sourceChip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
    paddingHorizontal: 10,
    paddingVertical: 5,
    borderRadius: Radii.pill,
    maxWidth: 200,
  },
  sourceText: {
    fontSize: 12,
    flexShrink: 1,
  },
  desktopChip: {
    gap: 5,
    paddingHorizontal: 11,
  },
  desktopChipText: {
    fontWeight: '600',
  },
  boundaryRow: {
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 28,
    marginVertical: 14,
  },
  boundaryText: {
    fontSize: 12,
    fontWeight: '500',
    textAlign: 'center',
  },
});
