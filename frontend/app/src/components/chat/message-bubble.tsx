import * as WebBrowser from 'expo-web-browser';
import { memo, useCallback, useMemo, useState } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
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
import { FileAttachmentChip, RemoteImageBubble } from '@/components/chat/message-attachments';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { formatMessagePreview } from '@/lib/formatters/chat';
import { yukiApi } from '@/lib/api/yuki';
import { hapticSegment } from '@/lib/haptics';
import type { Message, MessagePart } from '@/lib/types/api';
import { SPRING_JELLY_PRESS } from '@/theme/motion';
import { useAppTheme } from '@/theme/theme-provider';
import { concentric, Radii, Typography } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

const MEDIA_INSET = 4;
const FILE_CHIP_RADIUS = concentric(Radii.bubble, 10);

interface WebSourceItem {
  title?: string;
  url?: string;
}

interface BrowserEntryItem {
  label?: string;
}

function parseWebSources(part: MessagePart): WebSourceItem[] {
  if (!Array.isArray(part.data)) return [];
  return (part.data as WebSourceItem[]).filter((s) => Boolean(s?.url));
}

function parseBrowserEntry(parts: MessagePart[] | undefined): BrowserEntryItem | null {
  const part = (parts ?? []).find((p) => p.type === 'browser_entry');
  if (!part) return null;
  if (typeof part.label === 'string' && part.label.trim()) {
    return { label: part.label.trim() };
  }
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
  onOpenBrowser?: (assistantId: string) => void;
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
  onOpenBrowser,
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

  const isMine = message.role === 'user';
  const browserTakeover = !isMine
    ? (message.parts ?? []).find((p) => p.type === 'browser_takeover' && p.takeoverId)
    : undefined;
  const [takeoverStatus, setTakeoverStatus] = useState<string>(browserTakeover?.status || 'pending');
  const [takeoverBusy, setTakeoverBusy] = useState(false);

  // 无限单流聊天：静默隐藏历史上下文边界项，仅展示真实系统提示文本
  if (message.parts?.some((p) => p.type === 'context_boundary')) {
    return null;
  }

  if (message.role === 'system_event') {
    const notice = message.contentText?.trim();
    if (!notice) return null;
    return (
      <View style={styles.boundaryRow}>
        <Text style={[styles.boundaryText, { color: palette.textTertiary }]}>{notice}</Text>
      </View>
    );
  }

  const imageParts = (message.parts ?? []).filter((p) => p.type === 'image' && p.assetId);
  const fileParts = (message.parts ?? []).filter((p) => p.type === 'file');
  const webSources = (message.parts ?? [])
    .filter((p) => p.type === 'web_sources')
    .flatMap(parseWebSources);
  const browserEntry = !isMine ? parseBrowserEntry(message.parts) : null;

  const textBody = message.contentText?.trim() ?? '';
  const hasImages = imageParts.length > 0;
  const hasStatus = Boolean(message._failed || message._optimistic);
  const hasTextOrFiles =
    Boolean(textBody) ||
    fileParts.length > 0 ||
    Boolean(replyToMessage) ||
    Boolean(message.replyToSeq) ||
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
          key={`${part.assetId}-${idx}`}
          assetId={part.assetId!}
          width={part.width}
          height={part.height}
          onPreview={onPreviewImage}
        />
      ))}

      {hasTextOrFiles ? (
        <View style={hasImages ? styles.mediaTextPad : styles.textContent}>
          {replyToMessage || message.replyToSeq ? (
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
              key={`${part.assetId ?? part.filename}-${idx}`}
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
            : FadeInDown.springify().damping(26).stiffness(340).mass(0.75)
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

            {browserTakeover?.takeoverId ? (
              <View style={[styles.takeoverCard, { backgroundColor: palette.fillSecondary }]}>
                <View style={styles.takeoverHeader}>
                  <AppIcon name="browser" size={14} color={palette.accent} />
                  <Text
                    numberOfLines={2}
                    style={[styles.takeoverTitle, { color: palette.text }]}
                  >
                    {browserTakeover.reason || t('browser.takeoverTitle')}
                  </Text>
                </View>
                {browserTakeover.instructions ? (
                  <Text style={[styles.takeoverSub, { color: palette.textSecondary }]}>
                    {browserTakeover.instructions}
                  </Text>
                ) : null}
                {takeoverStatus === 'pending' ? (
                  <View style={styles.takeoverActions}>
                    {onOpenBrowser ? (
                      <JellyPressable
                        compact
                        onPress={() => onOpenBrowser(message.assistantId)}
                      >
                        <View style={[styles.takeoverBtn, { backgroundColor: palette.accentSoft }]}>
                          <Text style={[styles.takeoverBtnText, { color: palette.accent }]}>
                            {t('browser.takeoverOpen')}
                          </Text>
                        </View>
                      </JellyPressable>
                    ) : null}
                    <JellyPressable
                      compact
                      disabled={takeoverBusy}
                      onPress={() => {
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
                      <View style={[styles.takeoverBtn, { backgroundColor: palette.accent }]}>
                        <Text style={[styles.takeoverBtnText, { color: '#FFFFFF' }]}>
                          {t('browser.takeoverComplete')}
                        </Text>
                      </View>
                    </JellyPressable>
                    <JellyPressable
                      compact
                      disabled={takeoverBusy}
                      onPress={() => {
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
                      <View style={[styles.takeoverBtn, { backgroundColor: palette.fillSubtle }]}>
                        <Text style={[styles.takeoverBtnText, { color: palette.textSecondary }]}>
                          {t('browser.takeoverCancel')}
                        </Text>
                      </View>
                    </JellyPressable>
                  </View>
                ) : (
                  <Text style={[styles.takeoverDone, { color: palette.textTertiary }]}>
                    {takeoverStatus === 'completed'
                      ? t('browser.takeoverCompleted')
                      : t('browser.takeoverCancelled')}
                  </Text>
                )}
              </View>
            ) : null}

            {browserEntry || webSources.length > 0 ? (
              <View style={styles.sourcesWrap}>
                {browserEntry && onOpenBrowser ? (
                  <JellyPressable
                    onPress={() => onOpenBrowser(message.assistantId)}
                    accessibilityRole="button"
                    accessibilityLabel={browserEntry.label || t('chat.openBrowser')}
                  >
                    <View
                      style={[
                        styles.sourceChip,
                        styles.browserChip,
                        { backgroundColor: palette.accentSoft },
                      ]}
                    >
                      <AppIcon name="browser" size={13} color={palette.accent} />
                      <Text
                        numberOfLines={1}
                        style={[
                          styles.sourceText,
                          styles.browserChipText,
                          { color: palette.accent },
                        ]}
                      >
                        {browserEntry.label || t('chat.openBrowser')}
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
  browserChip: {
    gap: 5,
    paddingHorizontal: 11,
  },
  browserChipText: {
    fontWeight: '600',
  },
  takeoverCard: {
    marginTop: 6,
    borderRadius: Radii.control,
    padding: 11,
    gap: 6,
    maxWidth: 300,
  },
  takeoverHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
  },
  takeoverTitle: {
    fontSize: 13,
    fontWeight: '600',
    flex: 1,
  },
  takeoverSub: {
    fontSize: 12,
    lineHeight: 17,
  },
  takeoverActions: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 6,
    marginTop: 2,
  },
  takeoverBtn: {
    paddingHorizontal: 11,
    paddingVertical: 6,
    borderRadius: Radii.pill,
  },
  takeoverBtnText: {
    fontSize: 12,
    fontWeight: '600',
  },
  takeoverDone: {
    fontSize: 11.5,
    fontWeight: '500',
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
