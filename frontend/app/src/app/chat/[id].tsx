import * as Clipboard from 'expo-clipboard';
import { Directory, File as ExpoFile, Paths } from 'expo-file-system';
import { Image } from 'expo-image';
import { useLocalSearchParams, useRouter } from 'expo-router';
import * as Sharing from 'expo-sharing';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ActivityIndicator,
  FlatList,
  Linking,
  Modal,
  Platform,
  ScrollView,
  StyleSheet,
  View,
  type NativeScrollEvent,
  type NativeSyntheticEvent,
} from 'react-native';
import { Gesture, GestureDetector, GestureHandlerRootView } from 'react-native-gesture-handler';
import Animated, {
  FadeIn,
  FadeOut,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withRepeat,
  withSequence,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { GlassComposer, type PendingAttachment } from '@/components/chat/glass-composer';
import { MessageBubble } from '@/components/chat/message-bubble';
import { GlassModal } from '@/components/glass/glass-modal';
import { GlassStage } from '@/components/glass/glass-stage';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text, AppTextInput } from '@/components/ui/app-text';
import { AvatarBadge } from '@/components/ui/avatar-badge';
import { useIme } from '@/components/ui/ime-provider';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import {
  formatAssistantLiveStatus,
  formatChatTimestamp,
  shouldShowChatTimestamp,
} from '@/lib/formatters/chat';
import { hapticSuccess } from '@/lib/haptics';
import type { Assistant, Message, MessagePart } from '@/lib/types/api';
import type { MessageSearchHit } from '@/lib/storage/chat-db';
import { ApprovalCard } from '@/components/chat/approval-card';
import {
  useChatActions,
  useChatAssistants,
  useChatDrafts,
  useChatTimeline,
} from '@/stores/chat-store';
import { SPRING_JELLY_PRESS } from '@/theme/motion';
import { useAppTheme } from '@/theme/theme-provider';
import { Radii, Typography } from '@/theme/tokens';
import { useAppTranslation } from '@/lib/i18n/provider';

const QUICK_STARTERS = [
  'chat.suggestIntro',
  'chat.suggestNews',
  'chat.suggestReminder',
] as const;

function ZoomableLightbox({
  uri,
  onClose,
  onNotify,
}: {
  uri: string | null;
  onClose: () => void;
  onNotify: (msg: string) => void;
}) {
  const { t } = useAppTranslation();
  const insets = useSafeAreaInsets();
  const [imgLoading, setImgLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const scale = useSharedValue(1);
  const savedScale = useSharedValue(1);
  const tx = useSharedValue(0);
  const ty = useSharedValue(0);
  const savedTx = useSharedValue(0);
  const savedTy = useSharedValue(0);

  const [prevUri, setPrevUri] = useState(uri);
  if (prevUri !== uri) {
    setPrevUri(uri);
    setImgLoading(Boolean(uri));
  }

  useEffect(() => {
    scale.set(1);
    savedScale.set(1);
    tx.set(0);
    ty.set(0);
    savedTx.set(0);
    savedTy.set(0);
  }, [uri, scale, savedScale, tx, ty, savedTx, savedTy]);

  const pinch = useMemo(
    () =>
      Gesture.Pinch()
        .onUpdate((e) => {
          scale.set(Math.max(1, Math.min(4, savedScale.get() * e.scale)));
        })
        .onEnd(() => {
          const cur = scale.get();
          if (cur <= 1.05) {
            scale.set(withSpring(1, SPRING_JELLY_PRESS));
            savedScale.set(1);
            tx.set(withSpring(0, SPRING_JELLY_PRESS));
            ty.set(withSpring(0, SPRING_JELLY_PRESS));
            savedTx.set(0);
            savedTy.set(0);
          } else {
            savedScale.set(cur);
          }
        }),
    [scale, savedScale, tx, ty, savedTx, savedTy],
  );

  const pan = useMemo(
    () =>
      Gesture.Pan()
        .onUpdate((e) => {
          if (savedScale.get() <= 1.05) return;
          tx.set(savedTx.get() + e.translationX);
          ty.set(savedTy.get() + e.translationY);
        })
        .onEnd(() => {
          if (savedScale.get() <= 1.05) return;
          savedTx.set(tx.get());
          savedTy.set(ty.get());
        }),
    [savedScale, savedTx, savedTy, tx, ty],
  );

  const doubleTap = useMemo(
    () =>
      Gesture.Tap()
        .numberOfTaps(2)
        .onEnd(() => {
          if (savedScale.get() > 1.1) {
            scale.set(withSpring(1, SPRING_JELLY_PRESS));
            savedScale.set(1);
            tx.set(withSpring(0, SPRING_JELLY_PRESS));
            ty.set(withSpring(0, SPRING_JELLY_PRESS));
            savedTx.set(0);
            savedTy.set(0);
          } else {
            scale.set(withSpring(2.2, SPRING_JELLY_PRESS));
            savedScale.set(2.2);
          }
        }),
    [scale, savedScale, tx, ty, savedTx, savedTy],
  );

  const gesture = useMemo(
    () => Gesture.Simultaneous(pinch, pan, doubleTap),
    [pinch, pan, doubleTap],
  );

  const imgAnimStyle = useAnimatedStyle(() => ({
    transform: [{ translateX: tx.value }, { translateY: ty.value }, { scale: scale.value }],
  }));

  const handleSaveOrShare = async () => {
    if (!uri || saving) return;
    setSaving(true);
    try {
      if (Platform.OS === 'web') {
        await Linking.openURL(uri);
        return;
      }
      let shareUri = uri;
      if (!uri.startsWith('file://')) {
        const dir = new Directory(Paths.cache, 'yuki-lightbox');
        if (!dir.exists) dir.create({ intermediates: true, idempotent: true });
        const target = new ExpoFile(dir, `yuki-image-${Date.now()}.jpg`);
        if (target.exists) target.delete();
        const downloaded = await ExpoFile.downloadFileAsync(uri, target, { idempotent: true });
        shareUri = downloaded.uri;
      }
      if (await Sharing.isAvailableAsync()) {
        await Sharing.shareAsync(shareUri);
      } else {
        onNotify(t('chat.imageSaved'));
      }
    } catch {
      onNotify(t('chat.saveImageFailed'));
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal
      visible={uri !== null}
      transparent
      animationType="fade"
      statusBarTranslucent
      onRequestClose={onClose}
    >
      <GestureHandlerRootView style={styles.lightboxBackdrop}>
        <View style={[styles.lightboxHeader, { paddingTop: insets.top + 10 }]}>
          <JellyPressable compact accessibilityLabel={t('common.close')} onPress={onClose}>
            <View style={styles.lightboxBtn}>
              <AppIcon name="close" size={20} color="#FFFFFF" />
            </View>
          </JellyPressable>
          <JellyPressable
            compact
            accessibilityLabel={t('chat.saveImage')}
            onPress={() => void handleSaveOrShare()}
            disabled={saving}
          >
            <View style={styles.lightboxBtn}>
              {saving ? (
                <ActivityIndicator size="small" color="#FFFFFF" />
              ) : (
                <AppIcon name="share" size={19} color="#FFFFFF" />
              )}
            </View>
          </JellyPressable>
        </View>

        <GestureDetector gesture={gesture}>
          <Animated.View style={[styles.lightboxStage, imgAnimStyle]}>
            {uri ? (
              <Image
                source={{ uri }}
                style={styles.lightboxImage}
                contentFit="contain"
                onLoadEnd={() => setImgLoading(false)}
                onError={() => setImgLoading(false)}
              />
            ) : null}
          </Animated.View>
        </GestureDetector>

        {imgLoading ? (
          <View style={styles.lightboxSpinner} pointerEvents="none">
            <ActivityIndicator size="large" color="#FFFFFF" />
          </View>
        ) : null}
      </GestureHandlerRootView>
    </Modal>
  );
}

export default function ChatScreen() {
  const { t, locale } = useAppTranslation();
  const { id, jumpSeq } = useLocalSearchParams<{ id: string; jumpSeq?: string }>();
  const assistantId = Array.isArray(id) ? id[0] : id;
  const initialJumpSeq = useMemo(() => {
    const raw = Array.isArray(jumpSeq) ? jumpSeq[0] : jumpSeq;
    const parsed = raw ? Number(raw) : Number.NaN;
    return Number.isFinite(parsed) && parsed > 0 ? Math.floor(parsed) : null;
  }, [jumpSeq]);
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { palette } = useAppTheme();
  const { height: keyboardHeight } = useIme();
  const restBottom = Math.max(insets.bottom, 10);

  const dockImeStyle = useAnimatedStyle(() => ({
    bottom: Math.max(0, keyboardHeight.get() - restBottom),
  }));

  const contentImeStyle = useAnimatedStyle(() => ({
    paddingBottom: Math.max(0, keyboardHeight.get() - restBottom),
  }));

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

  const currentDraft = assistantId ? draftsByAssistant[assistantId] : undefined;
  const [fallbackAssistant, setFallbackAssistant] = useState<Assistant | null>(null);
  const [loadingInitial, setLoadingInitial] = useState(true);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [hasMoreOlder, setHasMoreOlder] = useState(true);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [toastText, setToastText] = useState<string | null>(null);
  const [replyTarget, setReplyTarget] = useState<Message | null>(null);
  const [draftReplyDismissed, setDraftReplyDismissed] = useState(false);
  const [actionTarget, setActionTarget] = useState<Message | null>(null);
  const [showScrollBottom, setShowScrollBottom] = useState(false);
  const [unreadWhileScrolled, setUnreadWhileScrolled] = useState(0);
  const [newlyArrivedIds, setNewlyArrivedIds] = useState<Set<string>>(() => new Set());
  const [searchOpen, setSearchOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [searchHits, setSearchHits] = useState<MessageSearchHit[]>([]);
  const [searchIndex, setSearchIndex] = useState(0);
  const [highlightedSeq, setHighlightedSeq] = useState<number | null>(null);
  const [measuredTopHeight, setMeasuredTopHeight] = useState<number>(insets.top + 68);
  const [measuredBottomHeight, setMeasuredBottomHeight] = useState<number>(insets.bottom + 92);

  const listRef = useRef<FlatList<Message>>(null);
  const toastTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const highlightTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const pendingJumpSeqRef = useRef<number | null>(null);
  const consumedRouteJumpRef = useRef<string | null>(null);
  const hasAssistantInStoreRef = useRef(false);
  const showScrollBottomRef = useRef(false);
  const seenMaxSeqRef = useRef(0);
  const hydratedInitialRef = useRef(false);

  const showToast = useCallback((msg: string) => {
    setToastText(msg);
    if (toastTimer.current) clearTimeout(toastTimer.current);
    toastTimer.current = setTimeout(() => setToastText(null), 2200);
  }, []);

  const assistant = useMemo(
    () => assistants.find((a) => a.id === assistantId) ?? fallbackAssistant,
    [assistants, assistantId, fallbackAssistant],
  );

  useEffect(() => {
    hasAssistantInStoreRef.current = assistants.some((a) => a.id === assistantId);
  }, [assistants, assistantId]);

  const messages = useMemo(
    () => (assistantId ? (messagesByAssistant[assistantId] ?? []) : []),
    [assistantId, messagesByAssistant],
  );

  const approvals = useMemo(
    () => (assistantId ? (approvalsByAssistant[assistantId] ?? []) : []),
    [assistantId, approvalsByAssistant],
  );

  const messageBySeq = useMemo(() => {
    const map = new Map<number, Message>();
    for (const msg of messages) {
      if (msg.seq > 0) {
        map.set(Math.floor(msg.seq), msg);
      }
    }
    return map;
  }, [messages]);

  const draftReplySeq = currentDraft?.replyToSeq ?? null;
  const effectiveReplyTarget = useMemo(() => {
    if (replyTarget) return replyTarget;
    if (!draftReplyDismissed && draftReplySeq) {
      return messageBySeq.get(Math.floor(draftReplySeq)) ?? null;
    }
    return null;
  }, [replyTarget, draftReplyDismissed, draftReplySeq, messageBySeq]);

  const handleDraftChange = useCallback(
    (nextText: string, nextAttachments: PendingAttachment[]) => {
      if (!assistantId) return;
      const replySeq =
        effectiveReplyTarget && effectiveReplyTarget.seq > 0
          ? Math.floor(effectiveReplyTarget.seq)
          : null;
      setAssistantDraft(assistantId, {
        text: nextText,
        attachments: nextAttachments,
        replyToSeq: replySeq,
      });
    },
    [assistantId, effectiveReplyTarget, setAssistantDraft],
  );

  const handleSetReplyTarget = useCallback(
    (msg: Message | null) => {
      setReplyTarget(msg);
      setDraftReplyDismissed(msg === null);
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

  // 倒序用于 inverted FlatList（天然贴底，新消息零跳动）
  const invertedMessages = useMemo(() => [...messages].reverse(), [messages]);

  const [prevAssistantId, setPrevAssistantId] = useState(assistantId);
  if (prevAssistantId !== assistantId) {
    setPrevAssistantId(assistantId);
    setUnreadWhileScrolled(0);
    setNewlyArrivedIds(new Set());
  }

  useEffect(() => {
    seenMaxSeqRef.current = 0;
    hydratedInitialRef.current = false;
  }, [assistantId]);

  useEffect(() => {
    if (loadingInitial) return;
    const confirmedMax = messages.reduce((acc, m) => (m.seq > 0 ? Math.max(acc, m.seq) : acc), 0);
    if (!hydratedInitialRef.current) {
      hydratedInitialRef.current = true;
      seenMaxSeqRef.current = confirmedMax;
      return;
    }
    if (confirmedMax > seenMaxSeqRef.current) {
      const fresh = messages.filter((m) => m.seq > seenMaxSeqRef.current);
      seenMaxSeqRef.current = confirmedMax;
      if (fresh.length > 0) {
        setNewlyArrivedIds((prev) => {
          const next = new Set(prev);
          for (const m of fresh) next.add(m.id);
          return next;
        });
        if (showScrollBottomRef.current) {
          const peerCount = fresh.filter((m) => m.role !== 'user').length;
          if (peerCount > 0) {
            setUnreadWhileScrolled((c) => c + peerCount);
          }
        }
      }
    }
  }, [loadingInitial, messages]);

  useEffect(() => {
    if (!assistantId) return;
    setActiveChatId(assistantId);
    return () => {
      setActiveChatId(null);
      if (toastTimer.current) clearTimeout(toastTimer.current);
    };
  }, [assistantId, setActiveChatId]);

  useEffect(() => {
    if (!assistantId) return;
    let active = true;

    const ensureAssistant = hasAssistantInStoreRef.current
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

    Promise.all([ensureAssistant, loadMessages(assistantId), loadPendingApprovals(assistantId)])
      .then(([, loaded]) => {
        if (!active) return;
        if (loaded.length < 40) setHasMoreOlder(false);
        const latestSeq = loaded.reduce((acc, m) => Math.max(acc, m.seq), 0);
        if (latestSeq > 0) {
          markRead(assistantId, latestSeq);
        }
      })
      .finally(() => {
        if (active) setLoadingInitial(false);
      });

    return () => {
      active = false;
    };
  }, [assistantId, loadMessages, loadPendingApprovals, markRead, upsertAssistantLocal]);

  const handleLoadOlder = async () => {
    if (!assistantId || loadingOlder || !hasMoreOlder || messages.length === 0) return;
    const oldestSeq = messages[0]?.seq;
    if (!oldestSeq || oldestSeq <= 1) {
      setHasMoreOlder(false);
      return;
    }
    setLoadingOlder(true);
    try {
      const older = await loadMessages(assistantId, Math.floor(oldestSeq));
      if (older.length < 40) setHasMoreOlder(false);
    } finally {
      setLoadingOlder(false);
    }
  };

  const handleSend = async (text: string, parts: MessagePart[], replyToSeq?: number) => {
    if (!assistantId) return;
    try {
      await sendMessage(assistantId, text, parts, replyToSeq);
    } catch (err) {
      showToast(err instanceof ApiError ? err.message : t('chat.sendFailedTip'));
    }
  };

  const handleCopyMessage = async (msg: Message) => {
    setActionTarget(null);
    const body = msg.contentText?.trim();
    if (!body) return;
    await Clipboard.setStringAsync(body);
    hapticSuccess();
    showToast(t('chat.copiedText'));
  };

  const handleScroll = useCallback((e: NativeSyntheticEvent<NativeScrollEvent>) => {
    const offsetY = e.nativeEvent.contentOffset.y;
    setShowScrollBottom((prev) => {
      if (!prev && offsetY > 240) {
        showScrollBottomRef.current = true;
        return true;
      }
      if (prev && offsetY < 140) {
        showScrollBottomRef.current = false;
        setUnreadWhileScrolled(0);
        return false;
      }
      return prev;
    });
  }, []);

  const scrollToLatest = () => {
    listRef.current?.scrollToOffset({ offset: 0, animated: true });
    showScrollBottomRef.current = false;
    setShowScrollBottom(false);
    setUnreadWhileScrolled(0);
  };

  const triggerHighlight = useCallback((seq: number) => {
    setHighlightedSeq(seq);
    if (highlightTimer.current) clearTimeout(highlightTimer.current);
    highlightTimer.current = setTimeout(() => setHighlightedSeq(null), 1900);
  }, []);

  const jumpToMessageSeq = useCallback(
    async (targetSeq: number) => {
      if (!assistantId || targetSeq <= 0) return;
      const seq = Math.floor(targetSeq);
      const loaded = await ensureMessageSeqLoaded(assistantId, seq);
      if (!loaded) {
        showToast(t('chat.quotedUnavailable'));
        return;
      }
      pendingJumpSeqRef.current = seq;
      const idx = invertedMessages.findIndex((m) => m.seq > 0 && Math.floor(m.seq) === seq);
      if (idx >= 0) {
        pendingJumpSeqRef.current = null;
        listRef.current?.scrollToIndex({ index: idx, animated: true, viewPosition: 0.5 });
        triggerHighlight(seq);
      }
    },
    [assistantId, ensureMessageSeqLoaded, invertedMessages, showToast, t, triggerHighlight],
  );

  // Fulfill deferred scroll once newly loaded older messages render into invertedMessages
  useEffect(() => {
    const seq = pendingJumpSeqRef.current;
    if (!seq) return;
    const idx = invertedMessages.findIndex((m) => m.seq > 0 && Math.floor(m.seq) === seq);
    if (idx < 0) return;
    pendingJumpSeqRef.current = null;
    const timer = setTimeout(() => {
      listRef.current?.scrollToIndex({ index: idx, animated: true, viewPosition: 0.5 });
      triggerHighlight(seq);
    }, 60);
    return () => clearTimeout(timer);
  }, [invertedMessages, triggerHighlight]);

  // Handle incoming jumpSeq route parameter from global message history search
  useEffect(() => {
    if (!assistantId || !initialJumpSeq) return;
    const key = `${assistantId}:${initialJumpSeq}`;
    if (consumedRouteJumpRef.current === key) return;
    consumedRouteJumpRef.current = key;
    let active = true;
    ensureMessageSeqLoaded(assistantId, initialJumpSeq)
      .then((ok) => {
        if (!active || !ok) return;
        pendingJumpSeqRef.current = initialJumpSeq;
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, [assistantId, initialJumpSeq, ensureMessageSeqLoaded]);

  // In-chat full-text search via encrypted SQLite FTS5 + CJK substring fallback
  const trimmedSearch = searchQuery.trim();
  useEffect(() => {
    if (!assistantId || !searchOpen || !trimmedSearch) return;
    let active = true;
    const timer = setTimeout(() => {
      searchMessages(trimmedSearch, assistantId, 60)
        .then((hits) => {
          if (!active) return;
          setSearchHits(hits);
          setSearchIndex(0);
          if (hits.length > 0) {
            void jumpToMessageSeq(hits[0].seq);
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
  }, [assistantId, searchOpen, trimmedSearch, searchMessages, jumpToMessageSeq]);

  const activeSearchHits = searchOpen && trimmedSearch ? searchHits : [];

  const handleStepSearch = (delta: number) => {
    if (activeSearchHits.length === 0) return;
    const nextIdx = (searchIndex + delta + activeSearchHits.length) % activeSearchHits.length;
    setSearchIndex(nextIdx);
    void jumpToMessageSeq(activeSearchHits[nextIdx].seq);
  };

  const handleJumpToQuote = useCallback(
    (seq: number) => {
      void jumpToMessageSeq(seq);
    },
    [jumpToMessageSeq],
  );

  const activeRun = assistantId ? activeRuns[assistantId] : undefined;
  const liveLabel = formatAssistantLiveStatus(assistant?.status, activeRun?.toolName, t);
  const reducedMotion = useReducedMotion();
  const statusPulse = useSharedValue(1);
  const showStatusPulse = Boolean(liveLabel) || wsState === 'reconnecting';

  useEffect(() => {
    if (!showStatusPulse || reducedMotion) {
      statusPulse.set(1);
      return;
    }
    statusPulse.set(
      withRepeat(
        withSequence(withTiming(0.38, { duration: 750 }), withTiming(1, { duration: 750 })),
        -1,
        false,
      ),
    );
  }, [showStatusPulse, reducedMotion, statusPulse]);

  const statusDotStyle = useAnimatedStyle(() => ({
    opacity: statusPulse.value,
    transform: [{ scale: 0.85 + statusPulse.value * 0.2 }],
  }));

  const headerSubtitle =
    wsState === 'reconnecting'
      ? t('chat.reconnecting')
      : liveLabel
        ? liveLabel
        : wsState === 'disconnected'
          ? t('chat.offline')
          : t('chat.online');
  const headerSubtitleColor =
    wsState === 'reconnecting'
      ? palette.warning
      : liveLabel
        ? palette.accent
        : wsState === 'connected'
          ? palette.textSecondary
          : palette.textTertiary;

  const topHeaderHeight = Math.max(insets.top + 68, measuredTopHeight);
  const bottomDockPadding = Math.max(insets.bottom + 92, measuredBottomHeight);

  const overlay = (
    <View style={StyleSheet.absoluteFill} pointerEvents="box-none">
      {/* 顶部悬浮导航岛 */}
      <View
        pointerEvents="box-none"
        onLayout={(e) => {
          const h = Math.ceil(e.nativeEvent.layout.height);
          if (h > 0 && Math.abs(h - measuredTopHeight) > 2) {
            setMeasuredTopHeight(h);
          }
        }}
        style={[styles.topOverlay, { paddingTop: insets.top + 8 }]}
      >
        <View style={styles.navBarRow} pointerEvents="box-none">
          <JellyPressable compact accessibilityLabel={t('common.back')} onPress={() => router.back()}>
            <LiquidGlassSurface
              variant="island"
              radius={Radii.pill}
              floating
              contentStyle={styles.navCircle}
            >
              <AppIcon name="back" size={20} color={palette.text} />
            </LiquidGlassSurface>
          </JellyPressable>

          <View style={styles.centerPillWrap}>
            <LiquidGlassSurface
              variant="island"
              radius={Radii.pill}
              floating
              interactive
              contentStyle={styles.centerPillInner}
            >
              <JellyPressable
                onPress={() => {
                  if (assistantId) {
                    router.push({ pathname: '/assistant/[id]', params: { id: assistantId } });
                  }
                }}
                style={styles.centerPillMain}
              >
                <AvatarBadge
                  name={assistant?.name ?? t('chat.assistant')}
                  seed={assistantId}
                  assetId={assistant?.avatarAssetId}
                  size={32}
                  online={Boolean(liveLabel)}
                  dotColor={palette.accent}
                />
                <View style={styles.titleMeta}>
                  <Text numberOfLines={1} style={[styles.navName, { color: palette.text }]}>
                    {assistant?.name ?? t('chat.conversation')}
                  </Text>
                  <View style={styles.navSubRow}>
                    {showStatusPulse ? (
                      <Animated.View
                        style={[
                          styles.navStatusDot,
                          { backgroundColor: headerSubtitleColor },
                          statusDotStyle,
                        ]}
                      />
                    ) : null}
                    <Text
                      numberOfLines={1}
                      style={[
                        styles.navSub,
                        liveLabel ? styles.navSubActive : null,
                        { color: headerSubtitleColor },
                      ]}
                    >
                      {headerSubtitle}
                    </Text>
                  </View>
                </View>
              </JellyPressable>
            </LiquidGlassSurface>
          </View>

          <View style={styles.rightActions}>
            <JellyPressable
              compact
              accessibilityLabel={searchOpen ? t('common.close') : t('chats.search')}
              onPress={() => {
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
            >
              <LiquidGlassSurface
                variant="island"
                radius={Radii.pill}
                floating
                contentStyle={styles.navCircle}
              >
                <AppIcon
                  name={searchOpen ? 'close' : 'search'}
                  size={18}
                  color={searchOpen ? palette.accent : palette.text}
                />
              </LiquidGlassSurface>
            </JellyPressable>

            <JellyPressable
              compact
              accessibilityLabel={t('schedule.title')}
              onPress={() => {
                if (assistantId) {
                  router.push({
                    pathname: '/assistant/[id]/schedules',
                    params: { id: assistantId },
                  });
                }
              }}
            >
              <LiquidGlassSurface
                variant="island"
                radius={Radii.pill}
                floating
                contentStyle={styles.navCircle}
              >
                <AppIcon name="clock" size={19} color={palette.text} />
              </LiquidGlassSurface>
            </JellyPressable>
          </View>
        </View>

        {searchOpen ? (
          <View style={styles.inChatSearchWrap}>
            <LiquidGlassSurface
              variant="island"
              radius={Radii.pill}
              floating
              contentStyle={styles.inChatSearchBar}
            >
              <AppIcon name="search" size={16} color={palette.textTertiary} />
              <AppTextInput
                autoFocus
                placeholder={t('chat.searchHistoryPlaceholder')}
                placeholderTextColor={palette.textTertiary}
                value={searchQuery}
                onChangeText={setSearchQuery}
                returnKeyType="search"
                onSubmitEditing={() => {
                  if (activeSearchHits.length > 0) {
                    void jumpToMessageSeq(activeSearchHits[searchIndex]?.seq ?? activeSearchHits[0].seq);
                  }
                }}
                style={[styles.inChatSearchInput, { color: palette.text }]}
              />
              {trimmedSearch ? (
                <Text style={[styles.inChatSearchCount, { color: palette.textSecondary }]}>
                  {activeSearchHits.length > 0
                    ? `${searchIndex + 1}/${activeSearchHits.length}`
                    : t('chat.searchNoResults')}
                </Text>
              ) : null}
              {activeSearchHits.length > 1 ? (
                <View style={styles.inChatSearchNav}>
                  <JellyPressable
                    compact
                    accessibilityLabel={t('chat.prevMatch')}
                    onPress={() => handleStepSearch(1)}
                  >
                    <View style={styles.searchStepBtn}>
                      <AppIcon name="chevron-up" size={16} color={palette.text} />
                    </View>
                  </JellyPressable>
                  <JellyPressable
                    compact
                    accessibilityLabel={t('chat.nextMatch')}
                    onPress={() => handleStepSearch(-1)}
                  >
                    <View style={styles.searchStepBtn}>
                      <AppIcon name="chevron-down" size={16} color={palette.text} />
                    </View>
                  </JellyPressable>
                </View>
              ) : null}
            </LiquidGlassSurface>
          </View>
        ) : null}

        {toastText ? (
          <View style={styles.toastWrap} pointerEvents="none">
            <LiquidGlassSurface
              variant="chip"
              radius={Radii.pill}
              floating
              contentStyle={styles.toastInner}
            >
              <Text style={[styles.toastText, { color: palette.text }]}>{toastText}</Text>
            </LiquidGlassSurface>
          </View>
        ) : null}
      </View>

      {/* 底部悬浮回底按钮 + 液态玻璃输入岛（120fps 紧贴 IME 上缘） */}
      <Animated.View
        pointerEvents="box-none"
        onLayout={(e) => {
          const h = Math.ceil(e.nativeEvent.layout.height);
          if (h > 0 && Math.abs(h - measuredBottomHeight) > 2) {
            setMeasuredBottomHeight(h);
          }
        }}
        style={[styles.bottomDock, dockImeStyle]}
      >
        {showScrollBottom ? (
          <Animated.View
            entering={FadeIn.duration(160)}
            exiting={FadeOut.duration(140)}
            style={styles.scrollBottomWrap}
            pointerEvents="box-none"
          >
            <JellyPressable
              compact
              accessibilityLabel={t('chat.scrollToBottom')}
              onPress={scrollToLatest}
            >
              <View>
                <LiquidGlassSurface
                  variant="island"
                  radius={Radii.pill}
                  floating
                  contentStyle={styles.scrollBottomCircle}
                >
                  <AppIcon name="chevron-down" size={20} color={palette.text} />
                </LiquidGlassSurface>
                {unreadWhileScrolled > 0 ? (
                  <View style={[styles.scrollBadge, { backgroundColor: palette.accentFill }]}>
                    <Text maxFontSizeMultiplier={1.2} style={styles.scrollBadgeText}>
                      {unreadWhileScrolled > 99 ? '99+' : String(unreadWhileScrolled)}
                    </Text>
                  </View>
                ) : null}
              </View>
            </JellyPressable>
          </Animated.View>
        ) : null}

        <GlassComposer
          key={assistantId ?? 'composer'}
          bottomInset={insets.bottom}
          initialText={currentDraft?.text ?? ''}
          initialAttachments={currentDraft?.attachments ?? []}
          replyTarget={effectiveReplyTarget}
          replySenderName={assistant?.name}
          isRunning={Boolean(liveLabel || activeRun)}
          onCancelRun={assistantId ? () => void cancelActiveRun(assistantId) : undefined}
          onCancelReply={() => handleSetReplyTarget(null)}
          onDraftChange={handleDraftChange}
          onSend={async (text, parts, replyToSeq) => {
            if (assistantId) {
              clearAssistantDraft(assistantId);
            }
            setDraftReplyDismissed(false);
            await handleSend(text, parts, replyToSeq);
          }}
          onOpenSchedules={() => {
            if (assistantId) {
              router.push({
                pathname: '/assistant/[id]/schedules',
                params: { id: assistantId },
              });
            }
          }}
          onError={showToast}
        />
      </Animated.View>
    </View>
  );

  return (
    <GlassStage overlay={overlay}>
      <Animated.View style={[styles.flex, contentImeStyle]}>
        {loadingInitial && messages.length === 0 ? (
          <View style={styles.centerLoading}>
            <ActivityIndicator size="small" color={palette.accent} />
          </View>
        ) : messages.length === 0 ? (
          <ScrollView
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={[
              styles.welcomeWrap,
              { paddingTop: topHeaderHeight + 24, paddingBottom: insets.bottom + 110 },
            ]}
          >
            <AvatarBadge
              name={assistant?.name ?? t('chat.assistant')}
              seed={assistantId}
              assetId={assistant?.avatarAssetId}
              size={74}
            />
            <Text style={[styles.welcomeName, { color: palette.text }]}>
              {assistant?.name ?? t('chat.newConversation')}
            </Text>
            {assistant?.bio ? (
              <Text style={[styles.welcomeBio, { color: palette.textSecondary }]}>
                {assistant.bio}
              </Text>
            ) : null}

            <View style={styles.starterCol}>
              {QUICK_STARTERS.map((starter) => (
                <JellyPressable
                  key={starter}
                  onPress={() => {
                    const text = t(starter);
                    void handleSend(text, [{ type: 'text', text }]);
                  }}
                  style={styles.starterFull}
                >
                  <View style={[styles.starterPill, { backgroundColor: palette.cardSurface }]}>
                    <Text style={[styles.starterText, { color: palette.text }]}>{t(starter)}</Text>
                    <AppIcon name="send" size={14} color={palette.accent} />
                  </View>
                </JellyPressable>
              ))}
            </View>
            {approvals.length > 0 && assistantId ? (
              <View style={{ width: '100%', marginTop: 12 }}>
                {approvals.map((approval) => (
                  <ApprovalCard
                    key={approval.id}
                    approval={approval}
                    onDecide={async (decision) => {
                      try {
                        await decideApproval(assistantId, approval.id, decision);
                      } catch (err) {
                        showToast(err instanceof ApiError ? err.message : t('common.actionFailed'));
                      }
                    }}
                  />
                ))}
              </View>
            ) : null}
          </ScrollView>
        ) : (
          <FlatList
            ref={listRef}
            data={invertedMessages}
            inverted
            keyExtractor={(item) => item.id}
            keyboardDismissMode="interactive"
            keyboardShouldPersistTaps="handled"
            onScroll={handleScroll}
            scrollEventThrottle={16}
            onScrollToIndexFailed={(info) => {
              listRef.current?.scrollToOffset({
                offset: Math.max(0, info.averageItemLength * info.index),
                animated: true,
              });
            }}
            onEndReached={() => void handleLoadOlder()}
            onEndReachedThreshold={0.25}
            contentContainerStyle={{
              paddingTop: bottomDockPadding + 8,
              paddingBottom: topHeaderHeight + 16,
              flexGrow: 1,
            }}
            ListHeaderComponent={
              approvals.length > 0 && assistantId ? (
                <View>
                  {approvals.map((approval) => (
                    <ApprovalCard
                      key={approval.id}
                      approval={approval}
                      onDecide={async (decision) => {
                        try {
                          await decideApproval(assistantId, approval.id, decision);
                        } catch (err) {
                          showToast(err instanceof ApiError ? err.message : t('common.actionFailed'));
                        }
                      }}
                    />
                  ))}
                </View>
              ) : undefined
            }
            ListFooterComponent={
              loadingOlder ? (
                <View style={styles.olderSpinner}>
                  <ActivityIndicator size="small" color={palette.textTertiary} />
                </View>
              ) : undefined
            }
            renderItem={({ item, index }) => {
              // 在 inverted 列表中，index + 1 是更早一条，index - 1 是更晚一条
              const earlier = invertedMessages[index + 1];
              const later = invertedMessages[index - 1];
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
                  message={item}
                  assistantName={assistant?.name}
                  replyToMessage={quoted}
                  prevSameSender={prevSameSender}
                  nextSameSender={nextSameSender}
                  timestampLabel={timestampLabel}
                  animateEnter={Boolean(item._optimistic || newlyArrivedIds.has(item.id))}
                  highlighted={
                    highlightedSeq !== null &&
                    item.seq > 0 &&
                    Math.floor(item.seq) === highlightedSeq
                  }
                  onPreviewImage={(url) => setPreviewUrl(url)}
                  onRetry={
                    assistantId ? (optId) => void retryMessage(assistantId, optId) : undefined
                  }
                  onQuickReply={(msg) => handleSetReplyTarget(msg)}
                  onJumpToQuote={handleJumpToQuote}
                  onOpenActions={(msg) => setActionTarget(msg)}
                  onOpenBrowser={(targetAssistantId) => {
                    const idToOpen = targetAssistantId || assistantId;
                    if (idToOpen) {
                      router.push({
                        pathname: '/assistant/[id]/browser',
                        params: { id: idToOpen },
                      });
                    }
                  }}
                  onNotify={showToast}
                />
              );
            }}
          />
        )}
      </Animated.View>

      {/* 长按消息快捷操作菜单 */}
      <GlassModal
        visible={actionTarget !== null}
        onClose={() => setActionTarget(null)}
        position="bottom"
      >
        {actionTarget ? (
          <View style={styles.sheetList}>
            {!actionTarget._optimistic ? (
              <JellyPressable
                onPress={() => {
                  const target = actionTarget;
                  setActionTarget(null);
                  handleSetReplyTarget(target);
                }}
              >
                <View style={styles.sheetRow}>
                  <AppIcon name="reply" size={19} color={palette.accent} />
                  <Text style={[styles.sheetRowText, { color: palette.text }]}>{t('chat.reply')}</Text>
                </View>
              </JellyPressable>
            ) : null}

            {actionTarget.contentText?.trim() ? (
              <JellyPressable onPress={() => void handleCopyMessage(actionTarget)}>
                <View style={styles.sheetRow}>
                  <AppIcon name="copy" size={19} color={palette.text} />
                  <Text style={[styles.sheetRowText, { color: palette.text }]}>{t('chat.copyText')}</Text>
                </View>
              </JellyPressable>
            ) : null}

            {actionTarget._failed && assistantId ? (
              <>
                <JellyPressable
                  onPress={() => {
                    const optId = actionTarget.id;
                    setActionTarget(null);
                    void retryMessage(assistantId, optId);
                  }}
                >
                  <View style={styles.sheetRow}>
                    <AppIcon name="refresh" size={19} color={palette.accent} />
                    <Text style={[styles.sheetRowText, { color: palette.accent }]}>{t('chat.resend')}</Text>
                  </View>
                </JellyPressable>
                <JellyPressable
                  onPress={() => {
                    const optId = actionTarget.id;
                    setActionTarget(null);
                    discardFailedMessage(assistantId, optId);
                  }}
                >
                  <View style={styles.sheetRow}>
                    <AppIcon name="trash" size={19} color={palette.danger} />
                    <Text style={[styles.sheetRowText, { color: palette.danger }]}>
                      {t('chat.discardFailed')}
                    </Text>
                  </View>
                </JellyPressable>
              </>
            ) : null}
          </View>
        ) : null}
      </GlassModal>

      <ZoomableLightbox
        uri={previewUrl}
        onClose={() => setPreviewUrl(null)}
        onNotify={showToast}
      />
    </GlassStage>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  centerLoading: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  olderSpinner: {
    paddingVertical: 14,
    alignItems: 'center',
  },
  welcomeWrap: {
    flexGrow: 1,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 24,
    gap: 10,
  },
  welcomeName: {
    fontSize: 22,
    fontWeight: '700',
    marginTop: 4,
  },
  welcomeBio: {
    fontSize: 14,
    textAlign: 'center',
    lineHeight: 20,
    marginBottom: 8,
  },
  starterCol: {
    width: '100%',
    gap: 10,
    marginTop: 8,
  },
  starterFull: {
    width: '100%',
  },
  starterPill: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 10,
    paddingHorizontal: 16,
    paddingVertical: 14,
    borderRadius: 18,
  },
  starterText: {
    flex: 1,
    fontSize: 14.5,
    fontWeight: '500',
  },
  topOverlay: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    paddingHorizontal: 14,
    zIndex: 20,
  },
  navBarRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 10,
  },
  navCircle: {
    width: 44,
    height: 44,
    alignItems: 'center',
    justifyContent: 'center',
  },
  centerPillWrap: {
    flex: 1,
    maxWidth: 260,
  },
  centerPillInner: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingLeft: 6,
    paddingRight: 14,
    paddingVertical: 6,
  },
  centerPillMain: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 9,
    minWidth: 0,
  },
  titleMeta: {
    flex: 1,
    minWidth: 0,
  },
  navName: {
    fontSize: 15,
    fontWeight: '700',
  },
  navSubRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 5,
    minWidth: 0,
  },
  navStatusDot: {
    width: 6,
    height: 6,
    borderRadius: 3,
  },
  navSub: {
    flexShrink: 1,
    fontSize: 11.5,
    fontWeight: '500',
  },
  navSubActive: {
    fontWeight: '600',
  },
  toastWrap: {
    alignItems: 'center',
    marginTop: 8,
  },
  toastInner: {
    paddingHorizontal: 14,
    paddingVertical: 6,
  },
  toastText: {
    fontSize: 12.5,
    fontWeight: '600',
  },
  bottomDock: {
    position: 'absolute',
    left: 0,
    right: 0,
    bottom: 0,
    justifyContent: 'flex-end',
  },
  scrollBottomWrap: {
    alignItems: 'flex-end',
    paddingRight: 16,
    marginBottom: 8,
  },
  scrollBottomCircle: {
    width: 40,
    height: 40,
    alignItems: 'center',
    justifyContent: 'center',
  },
  scrollBadge: {
    position: 'absolute',
    top: -6,
    right: -4,
    minWidth: 18,
    height: 18,
    borderRadius: 9,
    paddingHorizontal: 4,
    alignItems: 'center',
    justifyContent: 'center',
  },
  scrollBadgeText: {
    color: '#FFFFFF',
    fontSize: 10.5,
    fontWeight: '700',
    ...Typography.tabular,
  },
  sheetList: {
    paddingVertical: 2,
    gap: 2,
  },
  sheetRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 4,
    height: 48,
  },
  sheetRowText: {
    fontSize: 15.5,
    fontWeight: '500',
  },
  lightboxBackdrop: {
    flex: 1,
    backgroundColor: 'rgba(0,0,0,0.94)',
    alignItems: 'center',
    justifyContent: 'center',
  },
  lightboxHeader: {
    position: 'absolute',
    top: 0,
    left: 16,
    right: 16,
    zIndex: 10,
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  lightboxBtn: {
    width: 40,
    height: 40,
    borderRadius: 20,
    backgroundColor: 'rgba(255,255,255,0.16)',
    alignItems: 'center',
    justifyContent: 'center',
  },
  lightboxStage: {
    width: '100%',
    height: '82%',
    alignItems: 'center',
    justifyContent: 'center',
  },
  lightboxImage: {
    width: '100%',
    height: '100%',
  },
  lightboxSpinner: {
    position: 'absolute',
  },
  rightActions: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
  },
  inChatSearchWrap: {
    width: '100%',
    paddingTop: 4,
  },
  inChatSearchBar: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    height: 40,
    paddingHorizontal: 14,
  },
  inChatSearchInput: {
    flex: 1,
    height: 40,
    fontSize: 14.5,
    paddingVertical: 0,
    paddingHorizontal: 0,
  },
  inChatSearchCount: {
    fontSize: 12,
    fontWeight: '600',
    ...Typography.tabular,
  },
  inChatSearchNav: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 2,
  },
  searchStepBtn: {
    width: 26,
    height: 26,
    alignItems: 'center',
    justifyContent: 'center',
  },
});
