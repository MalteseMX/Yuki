import * as Clipboard from 'expo-clipboard';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ActivityIndicator,
  StyleSheet,
  useWindowDimensions,
  View,
} from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, {
  runOnJS,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { StickyKeyboardBar } from '@/components/browser/sticky-keyboard-bar';
import type { KeyEventStep } from '@/components/browser/keysym';
import { GlassConfirmModal } from '@/components/glass/glass-modal';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { showAppToast } from '@/components/glass/toast-host';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { hapticConfirm, hapticLongPress, hapticTap, hapticToggle } from '@/lib/haptics';
import { useAppTranslation } from '@/lib/i18n/provider';
import type { BrowserViewer } from '@/lib/types/api';
import {
  YukiVncView,
  type YukiVncConnectedEvent,
  type YukiVncDisconnectedEvent,
  type YukiVncErrorEvent,
  type YukiVncResizedEvent,
  type YukiVncViewRef,
} from '@/lib/vnc';
import { useChatAssistants } from '@/stores/chat-store';
import { SPRING_ISLAND_MORPH } from '@/theme/motion';
import { concentric, PALETTES, Radii, Typography } from '@/theme/tokens';

const HUD = PALETTES.dark;
const STATUS_BTN_RADIUS = concentric(Radii.modal, 16);

type PointerMode = 'touchpad' | 'direct';
type ConnectionPhase = 'starting' | 'connecting' | 'connected' | 'error';

const MIN_SCALE = 1;
const MAX_SCALE = 4;
const TOUCHPAD_SENSITIVITY = 1.35;

/**
 * Imperative VNC pointer/keyboard bridge held outside React render state so
 * 120fps gesture callbacks can dispatch RFB commands without React re-renders.
 */
class BrowserVncBridge {
  private view: YukiVncViewRef | null = null;
  fbWidth = 1440;
  fbHeight = 900;
  baseW = 1440;
  baseH = 900;
  offsetX = 0;
  offsetY = 0;
  winWidth = 1440;
  winHeight = 900;
  cursorX = 720;
  cursorY = 450;
  pointerMode: PointerMode = 'touchpad';
  dragHeld = false;

  attach(view: YukiVncViewRef | null) {
    this.view = view;
  }

  updateMetrics(metrics: {
    fbWidth: number;
    fbHeight: number;
    baseW: number;
    baseH: number;
    offsetX: number;
    offsetY: number;
    winWidth: number;
    winHeight: number;
    pointerMode: PointerMode;
  }) {
    this.fbWidth = metrics.fbWidth;
    this.fbHeight = metrics.fbHeight;
    this.baseW = metrics.baseW;
    this.baseH = metrics.baseH;
    this.offsetX = metrics.offsetX;
    this.offsetY = metrics.offsetY;
    this.winWidth = metrics.winWidth;
    this.winHeight = metrics.winHeight;
    this.pointerMode = metrics.pointerMode;
  }

  setCursor(x: number, y: number) {
    this.cursorX = x;
    this.cursorY = y;
  }

  sendKeySteps(steps: KeyEventStep[]) {
    const vnc = this.view;
    if (!vnc) return;
    void (async () => {
      for (const step of steps) {
        await vnc.sendKeyEvent(step.keysym, step.down);
      }
    })();
  }

  requestDesktopSize(w: number, h: number) {
    void this.view?.requestDesktopSize(w, h);
  }

  disconnect(): Promise<void> {
    return this.view?.disconnect().catch(() => undefined) ?? Promise.resolve();
  }

  screenToFb(sx: number, sy: number, curScale: number, curTx: number, curTy: number) {
    const centerX = this.winWidth / 2;
    const centerY = this.winHeight / 2;
    const unscaledX = (sx - centerX - curTx) / Math.max(0.1, curScale) + centerX;
    const unscaledY = (sy - centerY - curTy) / Math.max(0.1, curScale) + centerY;
    const relX = (unscaledX - this.offsetX) / Math.max(1, this.baseW);
    const relY = (unscaledY - this.offsetY) / Math.max(1, this.baseH);
    return {
      x: Math.max(0, Math.min(this.fbWidth - 1, Math.round(relX * this.fbWidth))),
      y: Math.max(0, Math.min(this.fbHeight - 1, Math.round(relY * this.fbHeight))),
    };
  }

  clickAt(x: number, y: number, buttonMask: number) {
    this.cursorX = x;
    this.cursorY = y;
    const vnc = this.view;
    if (!vnc) return;
    void vnc.sendPointerEvent(x, y, buttonMask).then(() => vnc.sendPointerEvent(x, y, 0));
  }

  handleSingleTap(sx: number, sy: number, curScale: number, curTx: number, curTy: number) {
    hapticTap();
    if (this.pointerMode === 'touchpad') {
      this.clickAt(this.cursorX, this.cursorY, 1);
    } else {
      const pt = this.screenToFb(sx, sy, curScale, curTx, curTy);
      this.clickAt(pt.x, pt.y, 1);
    }
  }

  handleRightClick(sx: number, sy: number, curScale: number, curTx: number, curTy: number) {
    hapticLongPress();
    if (this.pointerMode === 'touchpad') {
      this.clickAt(this.cursorX, this.cursorY, 4);
    } else {
      const pt = this.screenToFb(sx, sy, curScale, curTx, curTy);
      this.clickAt(pt.x, pt.y, 4);
    }
  }

  sendPointer(x: number, y: number, buttonMask: number) {
    this.cursorX = Math.max(0, Math.min(this.fbWidth - 1, Math.round(x)));
    this.cursorY = Math.max(0, Math.min(this.fbHeight - 1, Math.round(y)));
    this.dragHeld = buttonMask === 1;
    void this.view?.sendPointerEvent(this.cursorX, this.cursorY, buttonMask);
  }

  directMove(sx: number, sy: number, curScale: number, curTx: number, curTy: number, mask: number) {
    const pt = this.screenToFb(sx, sy, curScale, curTx, curTy);
    this.sendPointer(pt.x, pt.y, mask);
  }

  wheelScroll(direction: 'up' | 'down') {
    const mask = direction === 'up' ? 8 : 16;
    const x = this.cursorX;
    const y = this.cursorY;
    void this.view
      ?.sendPointerEvent(x, y, mask)
      .then(() => this.view?.sendPointerEvent(x, y, 0));
  }

  releaseDragIfNeeded() {
    if (this.dragHeld) {
      this.dragHeld = false;
      void this.view?.sendPointerEvent(this.cursorX, this.cursorY, 0);
    }
  }
}

function formatCountdown(seconds: number): string {
  const safe = Math.max(0, Math.floor(seconds));
  const mins = Math.floor(safe / 60);
  const secs = safe % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

export default function AssistantBrowserScreen() {
  const { t } = useAppTranslation();
  const { id } = useLocalSearchParams<{ id: string }>();
  const assistantId = Array.isArray(id) ? id[0] : id;
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { width: winWidth, height: winHeight } = useWindowDimensions();
  const reducedMotion = useReducedMotion();
  const { assistants } = useChatAssistants();
  const assistant = assistants.find((a) => a.id === assistantId);

  const [bridge] = useState(() => new BrowserVncBridge());
  const controlWsRef = useRef<WebSocket | null>(null);

  const [phase, setPhase] = useState<ConnectionPhase>('starting');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [viewer, setViewer] = useState<BrowserViewer | null>(null);
  const [fbSize, setFbSize] = useState({ width: 1440, height: 900 });
  const [remainingSec, setRemainingSec] = useState<number>(900);
  const [pointerMode, setPointerMode] = useState<PointerMode>('touchpad');
  const [keyboardBarOpen, setKeyboardBarOpen] = useState(true);
  const [imeFocused, setImeFocused] = useState(false);
  const [islandCollapsed, setIslandCollapsed] = useState(false);
  const [zoomLabel, setZoomLabel] = useState<string | null>(null);
  const [pauseModalOpen, setPauseModalOpen] = useState(false);
  const [pausing, setPausing] = useState(false);
  const [connectAttempt, setConnectAttempt] = useState(0);

  // Compute aspect-fitted base display rect inside the fullscreen stage
  const stageLayout = useMemo(() => {
    const aspect = fbSize.width / Math.max(1, fbSize.height);
    const winAspect = winWidth / Math.max(1, winHeight);
    let baseW: number;
    let baseH: number;
    if (winAspect > aspect) {
      baseH = winHeight;
      baseW = winHeight * aspect;
    } else {
      baseW = winWidth;
      baseH = winWidth / aspect;
    }
    return {
      baseW,
      baseH,
      offsetX: (winWidth - baseW) / 2,
      offsetY: (winHeight - baseH) / 2,
    };
  }, [fbSize.height, fbSize.width, winHeight, winWidth]);

  useEffect(() => {
    bridge.updateMetrics({
      fbWidth: fbSize.width,
      fbHeight: fbSize.height,
      baseW: stageLayout.baseW,
      baseH: stageLayout.baseH,
      offsetX: stageLayout.offsetX,
      offsetY: stageLayout.offsetY,
      winWidth,
      winHeight,
      pointerMode,
    });
  }, [bridge, fbSize, pointerMode, stageLayout, winHeight, winWidth]);

  // 120fps Reanimated zoom, pan, and virtual cursor state (zero React state churn!)
  const scale = useSharedValue(1);
  const savedScale = useSharedValue(1);
  const translateX = useSharedValue(0);
  const translateY = useSharedValue(0);
  const savedTranslateX = useSharedValue(0);
  const savedTranslateY = useSharedValue(0);
  const panStartX = useSharedValue(0);
  const panStartY = useSharedValue(0);
  const scrollAccum = useSharedValue(0);
  const cursorFbX = useSharedValue(720);
  const cursorFbY = useSharedValue(450);

  const reportZoomScale = useCallback((nextScale: number) => {
    if (nextScale <= 1.04) {
      setZoomLabel(null);
    } else {
      setZoomLabel(`${nextScale.toFixed(1)}×`);
    }
  }, []);

  const resetZoom = useCallback(() => {
    hapticTap();
    if (reducedMotion) {
      scale.set(1);
      translateX.set(0);
      translateY.set(0);
    } else {
      scale.set(withSpring(1, SPRING_ISLAND_MORPH));
      translateX.set(withSpring(0, SPRING_ISLAND_MORPH));
      translateY.set(withSpring(0, SPRING_ISLAND_MORPH));
    }
    savedScale.set(1);
    savedTranslateX.set(0);
    savedTranslateY.set(0);
    setZoomLabel(null);
  }, [reducedMotion, savedScale, savedTranslateX, savedTranslateY, scale, translateX, translateY]);

  // Start / resume browser sandbox and obtain short-lived native RFB + control credentials
  useEffect(() => {
    if (!assistantId) return;
    let active = true;

    yukiApi
      .startBrowser(assistantId)
      .then((res) => {
        if (!active) return;
        setViewer(res.viewer);
        setRemainingSec(res.viewer.runtimeRemainingSec || 900);
        setPhase('connecting');
        setErrorMsg(null);
      })
      .catch((err) => {
        if (!active) return;
        const msg = err instanceof ApiError ? err.message : t('assistant.browserFailed');
        setErrorMsg(msg);
        setPhase('error');
      });

    return () => {
      active = false;
    };
  }, [assistantId, connectAttempt, t]);

  // Runtime remaining countdown (15m E2B auto-pause awareness)
  useEffect(() => {
    if (phase !== 'connected' && phase !== 'connecting') return;
    const timer = setInterval(() => {
      setRemainingSec((prev) => (prev > 0 ? prev - 1 : 0));
    }, 1000);
    return () => clearInterval(timer);
  }, [phase]);

  // Open /ws/control WebSocket for UTF-8/Chinese text injection & bidirectional clipboard sync
  useEffect(() => {
    if (!viewer?.controlWsUrl) return;
    let closed = false;
    const ws = new WebSocket(viewer.controlWsUrl);
    controlWsRef.current = ws;

    const pingTimer = setInterval(() => {
      if (ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify({ type: 'ping' }));
      }
    }, 25_000);

    ws.onmessage = (event) => {
      if (closed || typeof event.data !== 'string') return;
      try {
        const msg = JSON.parse(event.data) as { type?: string; text?: string };
        if (msg.type === 'clipboard_changed' && typeof msg.text === 'string' && msg.text.length > 0) {
          void Clipboard.setStringAsync(msg.text).catch(() => undefined);
          showAppToast(t('browser.clipboardSynced'), 'default', 1800);
        }
      } catch {
        // ignore malformed control payloads
      }
    };

    return () => {
      closed = true;
      clearInterval(pingTimer);
      if (controlWsRef.current === ws) {
        controlWsRef.current = null;
      }
      try {
        ws.close();
      } catch {
        // ignore
      }
    };
  }, [viewer?.controlWsUrl, t]);

  // Disconnect native RFB cleanly on unmount
  useEffect(() => {
    return () => {
      void bridge.disconnect();
    };
  }, [bridge]);

  const handleVncConnected = useCallback(
    (evt: { nativeEvent: YukiVncConnectedEvent }) => {
      const { width, height } = evt.nativeEvent;
      if (width > 0 && height > 0) {
        setFbSize({ width, height });
        const cx = Math.round(width / 2);
        const cy = Math.round(height / 2);
        bridge.setCursor(cx, cy);
        cursorFbX.set(cx);
        cursorFbY.set(cy);
      }
      setPhase('connected');
      setErrorMsg(null);
    },
    [bridge, cursorFbX, cursorFbY],
  );

  const handleVncResized = useCallback(
    (evt: { nativeEvent: YukiVncResizedEvent }) => {
      const { width, height } = evt.nativeEvent;
      if (width > 0 && height > 0) {
        setFbSize({ width, height });
        const cx = Math.min(bridge.cursorX, width - 1);
        const cy = Math.min(bridge.cursorY, height - 1);
        bridge.setCursor(cx, cy);
        cursorFbX.set(cx);
        cursorFbY.set(cy);
      }
    },
    [bridge, cursorFbX, cursorFbY],
  );

  const handleVncDisconnected = useCallback(
    (evt: { nativeEvent: YukiVncDisconnectedEvent }) => {
      if (pausing) return;
      const reason = evt.nativeEvent.reason || t('browser.disconnected');
      setPhase((cur) => (cur === 'error' ? cur : 'error'));
      setErrorMsg(reason);
    },
    [pausing, t],
  );

  const handleVncError = useCallback(
    (evt: { nativeEvent: YukiVncErrorEvent }) => {
      setErrorMsg(evt.nativeEvent.message || t('assistant.browserFailed'));
      setPhase('error');
    },
    [t],
  );

  const handleSendKeySteps = useCallback(
    (steps: KeyEventStep[]) => {
      bridge.sendKeySteps(steps);
    },
    [bridge],
  );

  const handleInjectText = useCallback(
    (text: string) => {
      const ws = controlWsRef.current;
      if (ws && ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify({ type: 'inject_text', text }));
      } else {
        showAppToast(t('browser.controlUnavailable'), 'error', 2000);
      }
    },
    [t],
  );

  const dispatchSingleTap = useCallback(
    (sx: number, sy: number, curScale: number, curTx: number, curTy: number) => {
      bridge.handleSingleTap(sx, sy, curScale, curTx, curTy);
    },
    [bridge],
  );

  const dispatchRightClick = useCallback(
    (sx: number, sy: number, curScale: number, curTx: number, curTy: number) => {
      bridge.handleRightClick(sx, sy, curScale, curTx, curTy);
    },
    [bridge],
  );

  const dispatchPointer = useCallback(
    (x: number, y: number, mask: number) => {
      bridge.sendPointer(x, y, mask);
    },
    [bridge],
  );

  const dispatchDirectMove = useCallback(
    (sx: number, sy: number, curScale: number, curTx: number, curTy: number, mask: number) => {
      bridge.directMove(sx, sy, curScale, curTx, curTy, mask);
    },
    [bridge],
  );

  const dispatchWheel = useCallback(
    (dir: 'up' | 'down') => {
      bridge.wheelScroll(dir);
    },
    [bridge],
  );

  const dispatchReleaseDrag = useCallback(() => {
    bridge.releaseDragIfNeeded();
  }, [bridge]);

  // Compose 120fps GestureHandler gestures: Pinch zoom + Pan/Touchpad + Taps + LongPress
  const pinchGesture = useMemo(
    () =>
      Gesture.Pinch()
        .onStart(() => {
          savedScale.set(scale.get());
          savedTranslateX.set(translateX.get());
          savedTranslateY.set(translateY.get());
        })
        .onUpdate((e) => {
          const nextScale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, savedScale.get() * e.scale));
          scale.set(nextScale);
          const maxX = ((nextScale - 1) * stageLayout.baseW) / 2 + 40;
          const maxY = ((nextScale - 1) * stageLayout.baseH) / 2 + 80;
          if (nextScale <= 1.01) {
            translateX.set(0);
            translateY.set(0);
          } else {
            translateX.set(Math.max(-maxX, Math.min(maxX, savedTranslateX.get())));
            translateY.set(Math.max(-maxY, Math.min(maxY, savedTranslateY.get())));
          }
          runOnJS(reportZoomScale)(nextScale);
        })
        .onEnd(() => {
          if (scale.get() < 1.04) {
            scale.set(reducedMotion ? 1 : withTiming(1, { duration: 150 }));
            translateX.set(reducedMotion ? 0 : withTiming(0, { duration: 150 }));
            translateY.set(reducedMotion ? 0 : withTiming(0, { duration: 150 }));
            runOnJS(reportZoomScale)(1);
          }
        }),
    [
      reducedMotion,
      reportZoomScale,
      savedScale,
      savedTranslateX,
      savedTranslateY,
      scale,
      stageLayout.baseH,
      stageLayout.baseW,
      translateX,
      translateY,
    ],
  );

  // Two-finger pan: pans viewport when zoomed; scrolls remote mouse wheel when at 1x
  const twoFingerPan = useMemo(
    () =>
      Gesture.Pan()
        .minPointers(2)
        .maxPointers(2)
        .onStart(() => {
          savedTranslateX.set(translateX.get());
          savedTranslateY.set(translateY.get());
          scrollAccum.set(0);
        })
        .onUpdate((e) => {
          const s = scale.get();
          if (s > 1.03) {
            const maxX = ((s - 1) * stageLayout.baseW) / 2 + 40;
            const maxY = ((s - 1) * stageLayout.baseH) / 2 + 80;
            translateX.set(Math.max(-maxX, Math.min(maxX, savedTranslateX.get() + e.translationX)));
            translateY.set(Math.max(-maxY, Math.min(maxY, savedTranslateY.get() + e.translationY)));
          } else {
            const delta = e.translationY - scrollAccum.get();
            if (Math.abs(delta) >= 24) {
              scrollAccum.set(e.translationY);
              runOnJS(dispatchWheel)(delta > 0 ? 'up' : 'down');
            }
          }
        }),
    [
      dispatchWheel,
      savedTranslateX,
      savedTranslateY,
      scale,
      scrollAccum,
      stageLayout.baseH,
      stageLayout.baseW,
      translateX,
      translateY,
    ],
  );

  // One-finger pan: touchpad moves 120fps virtual cursor; direct mode pans when zoomed or drags at 1x
  const oneFingerPan = useMemo(
    () =>
      Gesture.Pan()
        .minPointers(1)
        .maxPointers(1)
        .minDistance(4)
        .onStart((e) => {
          panStartX.set(e.x);
          panStartY.set(e.y);
          savedTranslateX.set(translateX.get());
          savedTranslateY.set(translateY.get());
        })
        .onUpdate((e) => {
          const dx = e.x - panStartX.get();
          const dy = e.y - panStartY.get();
          panStartX.set(e.x);
          panStartY.set(e.y);

          if (pointerMode === 'touchpad') {
            const ratioX = (fbSize.width / Math.max(1, stageLayout.baseW)) * TOUCHPAD_SENSITIVITY;
            const ratioY = (fbSize.height / Math.max(1, stageLayout.baseH)) * TOUCHPAD_SENSITIVITY;
            const nx = Math.max(0, Math.min(fbSize.width - 1, cursorFbX.get() + dx * ratioX));
            const ny = Math.max(0, Math.min(fbSize.height - 1, cursorFbY.get() + dy * ratioY));
            cursorFbX.set(nx);
            cursorFbY.set(ny);
            runOnJS(dispatchPointer)(nx, ny, 0);
          } else if (scale.get() > 1.03) {
            const s = scale.get();
            const maxX = ((s - 1) * stageLayout.baseW) / 2 + 40;
            const maxY = ((s - 1) * stageLayout.baseH) / 2 + 80;
            translateX.set(Math.max(-maxX, Math.min(maxX, savedTranslateX.get() + e.translationX)));
            translateY.set(Math.max(-maxY, Math.min(maxY, savedTranslateY.get() + e.translationY)));
          } else {
            runOnJS(dispatchDirectMove)(e.x, e.y, scale.get(), translateX.get(), translateY.get(), 1);
          }
        })
        .onEnd(() => {
          runOnJS(dispatchReleaseDrag)();
        }),
    [
      cursorFbX,
      cursorFbY,
      dispatchDirectMove,
      dispatchPointer,
      dispatchReleaseDrag,
      fbSize.height,
      fbSize.width,
      panStartX,
      panStartY,
      pointerMode,
      savedTranslateX,
      savedTranslateY,
      scale,
      stageLayout.baseH,
      stageLayout.baseW,
      translateX,
      translateY,
    ],
  );

  const singleTapGesture = useMemo(
    () =>
      Gesture.Tap()
        .maxDuration(260)
        .onEnd((e, success) => {
          if (!success) return;
          runOnJS(dispatchSingleTap)(e.x, e.y, scale.get(), translateX.get(), translateY.get());
        }),
    [dispatchSingleTap, scale, translateX, translateY],
  );

  const twoFingerTapGesture = useMemo(
    () =>
      Gesture.Tap()
        .minPointers(2)
        .maxDuration(300)
        .onEnd((e, success) => {
          if (!success) return;
          runOnJS(dispatchRightClick)(e.x, e.y, scale.get(), translateX.get(), translateY.get());
        }),
    [dispatchRightClick, scale, translateX, translateY],
  );

  const longPressGesture = useMemo(
    () =>
      Gesture.LongPress()
        .minDuration(420)
        .onStart((e) => {
          runOnJS(dispatchRightClick)(e.x, e.y, scale.get(), translateX.get(), translateY.get());
        }),
    [dispatchRightClick, scale, translateX, translateY],
  );

  const composedGesture = useMemo(
    () =>
      Gesture.Simultaneous(
        pinchGesture,
        twoFingerPan,
        Gesture.Exclusive(twoFingerTapGesture, longPressGesture, oneFingerPan, singleTapGesture),
      ),
    [
      longPressGesture,
      oneFingerPan,
      pinchGesture,
      singleTapGesture,
      twoFingerPan,
      twoFingerTapGesture,
    ],
  );

  const canvasAnimatedStyle = useAnimatedStyle(() => ({
    transform: [
      { translateX: translateX.get() },
      { translateY: translateY.get() },
      { scale: scale.get() },
    ],
  }));

  const cursorAnimatedStyle = useAnimatedStyle(() => ({
    transform: [
      { translateX: (cursorFbX.get() / Math.max(1, fbSize.width)) * stageLayout.baseW - 7 },
      { translateY: (cursorFbY.get() / Math.max(1, fbSize.height)) * stageLayout.baseH - 7 },
    ],
  }));

  const handleToggleResolution = useCallback(() => {
    hapticTap();
    const isLandscape = fbSize.width >= fbSize.height;
    const nextW = isLandscape ? 900 : 1440;
    const nextH = isLandscape ? 1440 : 900;
    bridge.requestDesktopSize(nextW, nextH);
    showAppToast(
      isLandscape ? t('browser.resizePortrait') : t('browser.resizeLandscape'),
      'default',
      1600,
    );
  }, [bridge, fbSize.height, fbSize.width, t]);

  const handlePauseBrowser = useCallback(async () => {
    if (!assistantId || pausing) return;
    hapticConfirm();
    setPausing(true);
    try {
      await bridge.disconnect();
      await yukiApi.pauseBrowser(assistantId);
      setPauseModalOpen(false);
      showAppToast(t('browser.pausedSaved'), 'success', 2400);
      router.back();
    } catch (err) {
      showAppToast(err instanceof ApiError ? err.message : t('browser.pauseFailed'), 'error');
    } finally {
      setPausing(false);
    }
  }, [assistantId, bridge, pausing, router, t]);

  const handleRetry = useCallback(() => {
    hapticTap();
    setPhase('starting');
    setErrorMsg(null);
    setViewer(null);
    setConnectAttempt((n) => n + 1);
  }, []);

  const lowTimeWarning = remainingSec <= 120;

  return (
    <View style={styles.root}>
      <StatusBar style="light" hidden={islandCollapsed} />

      {/* Fullscreen interactive canvas (Pinch-to-Zoom + Pan + Touchpad/Direct Pointer) */}
      <GestureDetector gesture={composedGesture}>
        <View style={styles.stage}>
          <Animated.View
            style={[
              {
                width: stageLayout.baseW,
                height: stageLayout.baseH,
              },
              canvasAnimatedStyle,
            ]}
          >
            {viewer ? (
              <YukiVncView
                ref={(node) => bridge.attach(node)}
                rfbWsUrl={viewer.rfbWsUrl}
                vncPassword={viewer.vncPassword}
                style={styles.vncFill}
                onConnected={handleVncConnected}
                onResized={handleVncResized}
                onDisconnected={handleVncDisconnected}
                onError={handleVncError}
              />
            ) : null}

            {/* 120fps hardware-composited virtual cursor overlay in Touchpad mode */}
            {phase === 'connected' && pointerMode === 'touchpad' ? (
              <Animated.View
                pointerEvents="none"
                style={[styles.virtualCursor, cursorAnimatedStyle]}
              >
                <View style={styles.virtualCursorInner} />
              </Animated.View>
            ) : null}
          </Animated.View>
        </View>
      </GestureDetector>

      {/* Connecting / Error overlay */}
      {phase !== 'connected' ? (
        <View style={styles.overlayCenter} pointerEvents="box-none">
          <LiquidGlassSurface
            variant="sheet"
            tone="dark"
            floating
            radius={Radii.modal}
            style={styles.statusCardOuter}
            contentStyle={styles.statusCardContent}
          >
            {phase === 'error' ? (
              <>
                <View style={[styles.statusIconBadge, { backgroundColor: HUD.dangerSoft }]}>
                  <AppIcon name="browser" size={26} color={HUD.danger} />
                </View>
                <Text style={[styles.statusTitle, { color: HUD.text }]}>
                  {t('browser.connectionError')}
                </Text>
                <Text style={[styles.statusSubtitle, { color: HUD.textSecondary }]}>
                  {errorMsg ?? t('assistant.browserFailed')}
                </Text>
                <View style={styles.statusActions}>
                  <JellyPressable
                    onPress={() => router.back()}
                    style={styles.statusBtnFlex}
                  >
                    <View style={[styles.statusBtn, { backgroundColor: HUD.fillSubtle }]}>
                      <Text style={[styles.statusBtnText, { color: HUD.text }]}>
                        {t('common.back')}
                      </Text>
                    </View>
                  </JellyPressable>
                  <JellyPressable onPress={handleRetry} style={styles.statusBtnFlex}>
                    <View style={[styles.statusBtn, { backgroundColor: HUD.accent }]}>
                      <Text style={[styles.statusBtnText, { color: '#FFFFFF' }]}>
                        {t('common.retry')}
                      </Text>
                    </View>
                  </JellyPressable>
                </View>
              </>
            ) : (
              <>
                <View style={[styles.statusIconBadge, { backgroundColor: HUD.accentSoft }]}>
                  <ActivityIndicator size="small" color={HUD.accent} />
                </View>
                <Text style={[styles.statusTitle, { color: HUD.text }]}>
                  {phase === 'starting' ? t('browser.startingSandbox') : t('browser.connectingRfb')}
                </Text>
                <Text style={[styles.statusSubtitle, { color: HUD.textSecondary }]}>
                  {assistant?.name ?? t('assistant.browser')}
                </Text>
              </>
            )}
          </LiquidGlassSurface>
        </View>
      ) : null}

      {/* Top collapsible Dark Liquid Glass Control Island */}
      <View
        style={[styles.topBarWrap, { top: Math.max(insets.top, 12) + 8 }]}
        pointerEvents="box-none"
      >
        {islandCollapsed ? (
          <LiquidGlassSurface
            variant="chip"
            tone="dark"
            floating
            radius={Radii.pill}
            style={styles.collapsedPill}
          >
            <JellyPressable
              onPress={() => {
                hapticTap();
                setIslandCollapsed(false);
              }}
              accessibilityRole="button"
              accessibilityLabel={t('browser.expandToolbar')}
              style={styles.collapsedBtn}
            >
              <View
                style={[
                  styles.statusDot,
                  {
                    backgroundColor:
                      phase === 'connected'
                        ? HUD.success
                        : phase === 'error'
                          ? HUD.danger
                          : HUD.warning,
                  },
                ]}
              />
              <Text
                style={[styles.timerText, { color: lowTimeWarning ? HUD.danger : HUD.text }]}
              >
                {formatCountdown(remainingSec)}
              </Text>
              <AppIcon name="chevron-down" size={15} color={HUD.textSecondary} />
            </JellyPressable>
          </LiquidGlassSurface>
        ) : (
          <LiquidGlassSurface
            variant="island"
            tone="dark"
            floating
            radius={Radii.pill}
            style={styles.topIslandOuter}
            contentStyle={styles.topIslandContent}
          >
            <JellyPressable
              compact
              onPress={() => {
                hapticTap();
                router.back();
              }}
              accessibilityRole="button"
              accessibilityLabel={t('common.back')}
              style={styles.islandIconBtn}
            >
              <AppIcon name="back" size={20} color={HUD.text} />
            </JellyPressable>

            <View style={styles.statusPill}>
              <View
                style={[
                  styles.statusDot,
                  {
                    backgroundColor:
                      phase === 'connected'
                        ? HUD.success
                        : phase === 'error'
                          ? HUD.danger
                          : HUD.warning,
                  },
                ]}
              />
              <Text
                style={[
                  styles.timerText,
                  { color: lowTimeWarning ? HUD.danger : HUD.text },
                ]}
              >
                {formatCountdown(remainingSec)}
              </Text>
            </View>

            {zoomLabel ? (
              <JellyPressable
                compact
                onPress={resetZoom}
                accessibilityRole="button"
                accessibilityLabel={t('browser.resetZoom')}
                style={[styles.modePill, { backgroundColor: HUD.accentSoft }]}
              >
                <Text style={[styles.modeText, { color: HUD.accent }]}>{zoomLabel}</Text>
              </JellyPressable>
            ) : null}

            <View style={styles.islandSpacer} />

            {/* Touchpad vs Direct Touch toggle */}
            <JellyPressable
              compact
              onPress={() => {
                const next: PointerMode = pointerMode === 'touchpad' ? 'direct' : 'touchpad';
                hapticToggle(next === 'direct');
                setPointerMode(next);
                showAppToast(
                  next === 'touchpad' ? t('browser.modeTouchpad') : t('browser.modeDirect'),
                  'default',
                  1500,
                );
              }}
              accessibilityRole="button"
              accessibilityLabel={t('browser.togglePointerMode')}
              style={[
                styles.islandIconBtn,
                pointerMode === 'direct' && { backgroundColor: HUD.accentSoft },
              ]}
            >
              <AppIcon
                name={pointerMode === 'direct' ? 'hand' : 'cursor'}
                size={18}
                color={pointerMode === 'direct' ? HUD.accent : HUD.text}
              />
            </JellyPressable>

            {/* Resolution orientation resize */}
            <JellyPressable
              compact
              onPress={handleToggleResolution}
              accessibilityRole="button"
              accessibilityLabel={t('browser.toggleResolution')}
              style={styles.islandIconBtn}
            >
              <AppIcon name="rotate" size={18} color={HUD.text} />
            </JellyPressable>

            {/* Keyboard & Sticky-key bar toggle */}
            <JellyPressable
              compact
              onPress={() => {
                const next = !keyboardBarOpen;
                hapticToggle(next);
                setKeyboardBarOpen(next);
                if (!next) setImeFocused(false);
              }}
              accessibilityRole="button"
              accessibilityLabel={t('browser.toggleKeyboard')}
              style={[
                styles.islandIconBtn,
                keyboardBarOpen && { backgroundColor: HUD.accentSoft },
              ]}
            >
              <AppIcon
                name="keyboard"
                size={18}
                color={keyboardBarOpen ? HUD.accent : HUD.text}
              />
            </JellyPressable>

            {/* Pause & Backup */}
            <JellyPressable
              compact
              onPress={() => {
                hapticTap();
                setPauseModalOpen(true);
              }}
              accessibilityRole="button"
              accessibilityLabel={t('browser.pauseSave')}
              style={styles.islandIconBtn}
            >
              <AppIcon name="pause" size={18} color={HUD.warning} />
            </JellyPressable>

            {/* Collapse toolbar */}
            <JellyPressable
              compact
              onPress={() => {
                hapticTap();
                setIslandCollapsed(true);
              }}
              accessibilityRole="button"
              accessibilityLabel={t('browser.collapseToolbar')}
              style={styles.islandIconBtn}
            >
              <AppIcon name="chevron-up" size={18} color={HUD.textSecondary} />
            </JellyPressable>
          </LiquidGlassSurface>
        )}
      </View>

      {/* Termux-style Sticky-Key Floating Bar */}
      <StickyKeyboardBar
        visible={keyboardBarOpen && phase === 'connected'}
        imeFocused={imeFocused}
        onImeFocusedChange={setImeFocused}
        onSendKeySteps={handleSendKeySteps}
        onInjectText={handleInjectText}
      />

      {/* Pause & Save Confirmation */}
      <GlassConfirmModal
        visible={pauseModalOpen}
        title={t('browser.pauseConfirmTitle')}
        message={t('browser.pauseConfirmBody')}
        confirmText={t('browser.pauseSave')}
        cancelText={t('common.cancel')}
        danger={false}
        loading={pausing}
        onCancel={() => setPauseModalOpen(false)}
        onConfirm={handlePauseBrowser}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
    backgroundColor: '#000000',
  },
  stage: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
  vncFill: {
    width: '100%',
    height: '100%',
  },
  virtualCursor: {
    position: 'absolute',
    left: 0,
    top: 0,
    width: 14,
    height: 14,
    borderRadius: 7,
    backgroundColor: 'rgba(255, 255, 255, 0.92)',
    borderWidth: 1.5,
    borderColor: '#111827',
    alignItems: 'center',
    justifyContent: 'center',
  },
  virtualCursorInner: {
    width: 4,
    height: 4,
    borderRadius: 2,
    backgroundColor: '#0A84FF',
  },
  overlayCenter: {
    position: 'absolute',
    top: 0,
    right: 0,
    bottom: 0,
    left: 0,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 28,
    zIndex: 20,
  },
  statusCardOuter: {
    width: '100%',
    maxWidth: 300,
  },
  statusCardContent: {
    paddingVertical: 28,
    paddingHorizontal: 24,
    alignItems: 'center',
    gap: 10,
  },
  statusIconBadge: {
    width: 52,
    height: 52,
    borderRadius: 16,
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: 4,
  },
  statusTitle: {
    fontSize: 16.5,
    fontWeight: '700',
    textAlign: 'center',
  },
  statusSubtitle: {
    fontSize: 13.5,
    lineHeight: 19,
    textAlign: 'center',
  },
  statusActions: {
    flexDirection: 'row',
    width: '100%',
    gap: 10,
    marginTop: 10,
  },
  statusBtnFlex: {
    flex: 1,
  },
  statusBtn: {
    height: 44,
    borderRadius: STATUS_BTN_RADIUS,
    alignItems: 'center',
    justifyContent: 'center',
  },
  statusBtnText: {
    fontSize: 14.5,
    fontWeight: '600',
  },
  topBarWrap: {
    position: 'absolute',
    left: 12,
    right: 12,
    zIndex: 40,
    alignItems: 'center',
  },
  topIslandOuter: {
    width: '100%',
    maxWidth: 520,
  },
  topIslandContent: {
    height: 46,
    paddingHorizontal: 6,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
  },
  collapsedPill: {
    alignSelf: 'flex-end',
  },
  collapsedBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    paddingHorizontal: 13,
    height: 36,
  },
  islandIconBtn: {
    width: 36,
    height: 36,
    borderRadius: 18,
    alignItems: 'center',
    justifyContent: 'center',
  },
  statusPill: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    paddingHorizontal: 6,
  },
  statusDot: {
    width: 7,
    height: 7,
    borderRadius: 3.5,
  },
  timerText: {
    fontSize: 12,
    fontWeight: '700',
    ...Typography.tabular,
  },
  modePill: {
    paddingHorizontal: 8,
    paddingVertical: 3,
    borderRadius: Radii.pill,
  },
  modeText: {
    fontSize: 12,
    fontWeight: '700',
  },
  islandSpacer: {
    flex: 1,
  },
});
