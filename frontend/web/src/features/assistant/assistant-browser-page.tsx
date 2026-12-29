import RFB from '@novnc/novnc';
import {
  ApiError,
  Radii,
  type BrowserControlTab,
  type BrowserTakeover,
  type BrowserViewer,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { useNavigate, useParams } from 'react-router';
import { toast } from 'sonner';
import { resolveGatewayWsUrl, yukiApi } from '@/adapters/api.ts';
import { GlassConfirmModal } from '@/components/glass/glass-modal.tsx';
import {
  FloatingNavCircle,
  LiquidGlassSurface,
} from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { useSplitShell } from '@/layouts/shell-utils.ts';
import { cn } from '@/lib/cn.ts';
import { useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

type ConnectionPhase = 'starting' | 'connecting' | 'reconnecting' | 'connected' | 'error';

const MAX_AUTO_RECONNECTS = 4;

function formatCountdown(seconds: number): string {
  const safe = Math.max(0, Math.floor(seconds));
  const mins = Math.floor(safe / 60);
  const secs = safe % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

export default function AssistantBrowserPage() {
  const { t } = useAppTranslation();
  const { id: assistantId } = useParams<{ id: string }>();
  const navigate = useNavigate();
  const splitShell = useSplitShell();
  const { assistants } = useChatAssistants();
  const assistant = assistants.find((a) => a.id === assistantId);

  const stageRef = useRef<HTMLDivElement>(null);
  const rfbRef = useRef<RFB | null>(null);
  const controlWsRef = useRef<WebSocket | null>(null);
  const reconnectCountRef = useRef(0);
  const reconnectTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const renewingRef = useRef(false);
  const hasControlRef = useRef(false);
  const lastWatchHintRef = useRef(0);

  const [phase, setPhase] = useState<ConnectionPhase>('starting');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [viewer, setViewer] = useState<BrowserViewer | null>(null);
  const [remainingSec, setRemainingSec] = useState(900);
  const [pendingTakeover, setPendingTakeover] = useState<BrowserTakeover | null>(null);
  const [claimingControl, setClaimingControl] = useState(false);
  const [resolvingTakeover, setResolvingTakeover] = useState(false);
  const [liveStatusAnnouncement, setLiveStatusAnnouncement] = useState('');
  const [activeUrl, setActiveUrl] = useState('');
  const [tabs, setTabs] = useState<BrowserControlTab[]>([]);
  const [fullscreen, setFullscreen] = useState(false);
  const [textBarOpen, setTextBarOpen] = useState(false);
  const [injectInput, setInjectInput] = useState('');
  const [pauseOpen, setPauseOpen] = useState(false);
  const [pausing, setPausing] = useState(false);
  const [attempt, setAttempt] = useState(0);

  const hasControl = pendingTakeover !== null;
  const isUserInitiatedTakeover =
    pendingTakeover?.initiatedBy === 'user' || pendingTakeover?.reason === 'user_interrupt';

  useEffect(() => {
    hasControlRef.current = hasControl;
    if (rfbRef.current) {
      rfbRef.current.viewOnly = !hasControl;
    }
  }, [hasControl, phase]);

  useEffect(() => {
    if (!assistantId) return;
    let active = true;
    yukiApi
      .startBrowser(assistantId)
      .then((res) => {
        if (!active) return;
        setViewer(res.viewer);
        setRemainingSec(res.viewer.runtimeRemainingSec || 900);
        setPendingTakeover(res.pendingTakeover ?? null);
        setPhase('connecting');
        setErrorMsg(null);
      })
      .catch((err) => {
        if (!active) return;
        setErrorMsg(err instanceof ApiError ? err.message : t('assistant.browserFailed'));
        setPhase('error');
      });
    return () => {
      active = false;
    };
  }, [assistantId, attempt, t]);

  useEffect(() => {
    if (phase !== 'connected' && phase !== 'connecting' && phase !== 'reconnecting') return;
    const timer = setInterval(() => {
      setRemainingSec((prev) => (prev > 0 ? prev - 1 : 0));
    }, 1000);
    return () => clearInterval(timer);
  }, [phase]);

  // Auto-renew browser lease/ticket when remaining runtime drops below 60s while actively connected.
  useEffect(() => {
    if (!assistantId || phase !== 'connected' || remainingSec > 60 || renewingRef.current) return;
    renewingRef.current = true;
    yukiApi
      .startBrowser(assistantId)
      .then((res) => {
        setRemainingSec(res.viewer.runtimeRemainingSec || 900);
        if (res.pendingTakeover !== undefined) {
          setPendingTakeover(res.pendingTakeover ?? null);
        }
      })
      .catch(() => undefined)
      .finally(() => {
        renewingRef.current = false;
      });
  }, [assistantId, phase, remainingSec]);

  useEffect(() => {
    const container = stageRef.current;
    if (!viewer?.rfbWsUrl || !container) return;
    let disposed = false;
    let rfb: RFB | null = null;
    try {
      const targetWs = resolveGatewayWsUrl(viewer.rfbWsUrl);
      rfb = new RFB(container, targetWs, {
        credentials: { password: viewer.vncPassword },
      });
      rfb.scaleViewport = true;
      rfb.resizeSession = true;
      rfb.focusOnClick = true;
      rfb.viewOnly = !hasControlRef.current;
      rfb.background = '#09090b';
      rfbRef.current = rfb;

      const onConnect = () => {
        if (!disposed) {
          reconnectCountRef.current = 0;
          setPhase('connected');
          setErrorMsg(null);
        }
      };
      const onDisconnect = (evt: Event) => {
        if (disposed) return;
        const clean = (evt as CustomEvent<{ clean?: boolean }>).detail?.clean;
        if (!clean) {
          if (reconnectCountRef.current < MAX_AUTO_RECONNECTS) {
            reconnectCountRef.current += 1;
            const delayMs = Math.min(8000, 1000 * 2 ** (reconnectCountRef.current - 1));
            setPhase('reconnecting');
            setErrorMsg(null);
            reconnectTimerRef.current = setTimeout(() => {
              if (!disposed) {
                setAttempt((n) => n + 1);
              }
            }, delayMs);
          } else {
            setErrorMsg(t('assistant.browserFailed'));
            setPhase('error');
          }
        }
      };
      const onSecurityFail = () => {
        if (!disposed) {
          setErrorMsg(t('assistant.browserFailed'));
          setPhase('error');
        }
      };

      rfb.addEventListener('connect', onConnect);
      rfb.addEventListener('disconnect', onDisconnect);
      rfb.addEventListener('securityfailure', onSecurityFail);

      return () => {
        disposed = true;
        if (reconnectTimerRef.current) {
          clearTimeout(reconnectTimerRef.current);
          reconnectTimerRef.current = null;
        }
        rfb?.removeEventListener('connect', onConnect);
        rfb?.removeEventListener('disconnect', onDisconnect);
        rfb?.removeEventListener('securityfailure', onSecurityFail);
        try {
          rfb?.disconnect();
        } catch {
          // ignore
        }
        if (rfbRef.current === rfb) rfbRef.current = null;
      };
    } catch {
      return undefined;
    }
  }, [viewer?.rfbWsUrl, viewer?.vncPassword, t]);

  useEffect(() => {
    if (!viewer?.controlWsUrl) return;
    let closed = false;
    const ws = new WebSocket(resolveGatewayWsUrl(viewer.controlWsUrl));
    controlWsRef.current = ws;

    ws.onopen = () => {
      if (!closed) {
        ws.send(JSON.stringify({ type: 'get_state' }));
      }
    };

    const pingTimer = setInterval(() => {
      if (ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify({ type: 'ping' }));
      }
    }, 25_000);

    ws.onmessage = (event) => {
      if (closed || typeof event.data !== 'string') return;
      try {
        const msg = JSON.parse(event.data) as {
          type?: string;
          text?: string;
          url?: string;
          tabs?: BrowserControlTab[];
        };
        if (msg.type === 'clipboard_changed' && msg.text) {
          void navigator.clipboard?.writeText(msg.text).catch(() => undefined);
          toast(t('browser.clipboardSynced'));
        } else if (msg.type === 'browser_state') {
          if (typeof msg.url === 'string') setActiveUrl(msg.url);
          if (Array.isArray(msg.tabs)) setTabs(msg.tabs);
        }
      } catch {
        // ignore
      }
    };

    return () => {
      closed = true;
      clearInterval(pingTimer);
      if (controlWsRef.current === ws) controlWsRef.current = null;
      try {
        ws.close();
      } catch {
        // ignore
      }
    };
  }, [viewer?.controlWsUrl, t]);

  useEffect(() => {
    if (!fullscreen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setFullscreen(false);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [fullscreen]);

  const notifyWatchMode = useCallback(() => {
    const now = Date.now();
    if (now - lastWatchHintRef.current < 2400) return;
    lastWatchHintRef.current = now;
    toast(t('browser.watchModeHint'));
  }, [t]);

  const sendUtf8Text = useCallback(
    (rawText: string) => {
      if (!hasControlRef.current) {
        notifyWatchMode();
        return;
      }
      const ws = controlWsRef.current;
      if (!ws || ws.readyState !== WebSocket.OPEN) {
        rfbRef.current?.clipboardPasteFrom(rawText);
        return;
      }
      ws.send(JSON.stringify({ type: 'inject_text', text: rawText }));
    },
    [notifyWatchMode],
  );

  const sendNavAction = useCallback(
    (action: 'back' | 'forward' | 'reload' | 'switch_tab', targetId?: string) => {
      if (!hasControlRef.current) {
        notifyWatchMode();
        return;
      }
      const ws = controlWsRef.current;
      if (!ws || ws.readyState !== WebSocket.OPEN) return;
      ws.send(JSON.stringify({ type: 'nav', action, ...(targetId ? { targetId } : {}) }));
    },
    [notifyWatchMode],
  );

  const handleInjectSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (!injectInput) return;
    sendUtf8Text(injectInput);
    setInjectInput('');
  };

  const handlePasteClipboard = async () => {
    try {
      const clip = await navigator.clipboard.readText();
      if (clip) {
        sendUtf8Text(clip);
        toast(t('browser.clipboardSynced'));
      }
    } catch {
      toast.error(t('common.actionFailed'));
    }
  };

  const handleCopyUrl = () => {
    if (!activeUrl) return;
    void navigator.clipboard?.writeText(activeUrl).then(() => {
      toast(t('browser.urlCopied'));
    });
  };

  const handleClaimControl = async () => {
    if (!assistantId || claimingControl || hasControl) return;
    setClaimingControl(true);
    try {
      const takeover = await yukiApi.claimBrowserTakeover(assistantId);
      setPendingTakeover(takeover);
      setLiveStatusAnnouncement(t('browser.userControlClaimed'));
      toast(t('browser.userControlClaimed'));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setClaimingControl(false);
    }
  };

  const handleResolveTakeover = async (action: 'completed' | 'cancelled', resume?: boolean) => {
    if (!assistantId || !pendingTakeover || resolvingTakeover) return;
    const wasUserInitiated = isUserInitiatedTakeover;
    setResolvingTakeover(true);
    try {
      await yukiApi.resolveBrowserTakeover(
        assistantId,
        pendingTakeover.id,
        action,
        undefined,
        resume,
      );
      setPendingTakeover(null);
      const msg =
        action === 'completed' ? t('browser.takeoverCompleted') : t('browser.takeoverCancelled');
      setLiveStatusAnnouncement(msg);
      toast(msg);
      if (!wasUserInitiated && action === 'completed') {
        navigate(-1);
      }
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setResolvingTakeover(false);
    }
  };

  const handlePauseSandbox = async () => {
    if (!assistantId || pausing) return;
    setPausing(true);
    try {
      rfbRef.current?.disconnect();
      await yukiApi.pauseBrowser(assistantId);
      setPauseOpen(false);
      navigate(-1);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
    } finally {
      setPausing(false);
    }
  };

  const displayHost = activeUrl
    ? activeUrl.replace(/^https?:\/\//i, '').replace(/\/$/, '')
    : assistant?.name || t('assistant.browser');

  return (
    <div
      className={cn(
        'relative flex flex-col overflow-hidden bg-[#09090b] text-white',
        fullscreen ? 'fixed inset-0 z-50' : 'h-full w-full',
      )}
    >
      {/* Floating Dark Liquid Glass HUD Overlay */}
      <div className="pointer-events-none absolute inset-x-0 top-0 z-20 flex items-center justify-between gap-2 pt-[max(12px,env(safe-area-inset-top,12px))] pr-[max(14px,env(safe-area-inset-right,14px))] pl-[max(14px,env(safe-area-inset-left,14px))]">
        <div className="pointer-events-auto flex min-w-0 flex-1 items-center gap-2">
          {splitShell?.isRegular && !fullscreen ? (
            <FloatingNavCircle
              tone="dark"
              onClick={splitShell.toggleSidebar}
              ariaLabel={t('common.toggleSidebar')}
              size={44}
            >
              <AppIcon
                name="sidebar"
                size={18}
                color={splitShell.sidebarHidden ? '#409CFF' : '#FFFFFF'}
              />
            </FloatingNavCircle>
          ) : null}

          <FloatingNavCircle
            tone="dark"
            onClick={() => navigate(-1)}
            ariaLabel={t('common.back')}
            size={44}
          >
            <AppIcon name="back" size={20} color="#FFFFFF" />
          </FloatingNavCircle>

          <LiquidGlassSurface
            variant="island"
            tone="dark"
            radius={Radii.pill}
            floating
            className="flex h-[44px] min-w-0 max-w-[340px] items-center gap-1.5 px-2.5"
          >
            <span
              className={cn(
                'ml-1 size-2 shrink-0 rounded-full',
                phase === 'connected'
                  ? 'bg-[#30D158]'
                  : phase === 'error'
                    ? 'bg-[#FF6961]'
                    : 'yuki-live-dot bg-[#FFB340]',
              )}
            />
            <button
              type="button"
              onClick={() => sendNavAction('back')}
              aria-label={t('browser.navBack')}
              className="yuki-pressable hidden size-7 shrink-0 items-center justify-center rounded-full border-0 bg-transparent text-white/80 hover:bg-white/10 sm:flex"
            >
              <AppIcon name="back" size={14} color="currentColor" />
            </button>
            <button
              type="button"
              onClick={() => sendNavAction('reload')}
              aria-label={t('browser.navReload')}
              className="yuki-pressable hidden size-7 shrink-0 items-center justify-center rounded-full border-0 bg-transparent text-white/80 hover:bg-white/10 sm:flex"
            >
              <AppIcon name="refresh" size={13} color="currentColor" />
            </button>
            <button
              type="button"
              onClick={handleCopyUrl}
              title={activeUrl || displayHost}
              className="min-w-0 flex-1 truncate border-0 bg-transparent px-1 text-left text-[12.5px] font-medium text-white"
            >
              {displayHost}
            </button>
            {tabs.length > 1 ? (
              <span className="hidden shrink-0 rounded-full bg-white/12 px-1.5 py-0.5 text-[10.5px] font-semibold text-white/80 sm:inline">
                {tabs.length}
              </span>
            ) : null}
            <span className="tabular-nums hidden shrink-0 pr-1 text-[11.5px] font-medium text-white/65 md:inline">
              {formatCountdown(remainingSec)}
            </span>
          </LiquidGlassSurface>
        </div>

        <div className="pointer-events-auto flex shrink-0 items-center gap-2">
          <button
            type="button"
            disabled={claimingControl || resolvingTakeover || phase !== 'connected'}
            aria-pressed={hasControl}
            onClick={() => {
              if (hasControl) {
                void handleResolveTakeover('completed', isUserInitiatedTakeover ? true : undefined);
              } else {
                void handleClaimControl();
              }
            }}
            className={cn(
              'yuki-pressable flex h-[44px] shrink-0 items-center gap-2 rounded-full border-0 px-4 text-[13px] font-semibold transition-all duration-200 motion-reduce:transition-none focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white disabled:opacity-50',
              hasControl
                ? 'bg-[#0A84FF] text-white shadow-[0_0_0_2px_rgba(10,132,255,0.45),0_6px_20px_rgba(10,132,255,0.4)]'
                : 'bg-white/14 text-white backdrop-blur-md hover:bg-white/20',
            )}
          >
            <AppIcon name="hand" size={16} color="#FFFFFF" />
            <span>
              {claimingControl
                ? t('browser.takingControl')
                : hasControl
                  ? t('browser.youHaveControl')
                  : t('browser.takeControl')}
            </span>
          </button>

          <LiquidGlassSurface
            variant="island"
            tone="dark"
            radius={Radii.pill}
            floating
            className="flex h-[44px] shrink-0 items-center gap-0.5 px-1"
          >
            <button
              type="button"
              onClick={() => {
                if (!hasControl) {
                  notifyWatchMode();
                  return;
                }
                setTextBarOpen((v) => !v);
              }}
              aria-label={t('browser.toggleKeyboard')}
              aria-pressed={textBarOpen}
              className={cn(
                'yuki-pressable yuki-touch-target flex size-9 items-center justify-center rounded-full border-0',
                textBarOpen ? 'bg-[var(--accent-fill)] text-white' : 'bg-transparent text-white/85',
              )}
            >
              <AppIcon name="keyboard" size={17} color="currentColor" />
            </button>
            <button
              type="button"
              onClick={() => {
                if (!hasControl) {
                  notifyWatchMode();
                  return;
                }
                void handlePasteClipboard();
              }}
              aria-label={t('browser.pasteClipboard')}
              className="yuki-pressable yuki-touch-target hidden size-9 items-center justify-center rounded-full border-0 bg-transparent text-white/85 sm:flex"
            >
              <AppIcon name="copy" size={16} color="currentColor" />
            </button>
            <button
              type="button"
              onClick={() => setPauseOpen(true)}
              aria-label={t('browser.pauseSave')}
              className="yuki-pressable yuki-touch-target flex size-9 items-center justify-center rounded-full border-0 bg-transparent text-[#FFB340]"
            >
              <AppIcon name="pause" size={18} color="#FFB340" />
            </button>
            <button
              type="button"
              onClick={() => setFullscreen((v) => !v)}
              aria-label={fullscreen ? t('browser.collapseToolbar') : t('browser.expandToolbar')}
              aria-pressed={fullscreen}
              className="yuki-pressable yuki-touch-target flex size-9 items-center justify-center rounded-full border-0 bg-transparent text-white/85"
            >
              <AppIcon name={fullscreen ? 'contract' : 'expand'} size={17} color="currentColor" />
            </button>
          </LiquidGlassSurface>
        </div>
      </div>

      {/* Screen-reader live announcement for control ownership transitions */}
      <span className="sr-only" role="status" aria-live="polite">
        {liveStatusAnnouncement}
      </span>

      {/* Active Human Takeover Banner */}
      {pendingTakeover ? (
        <div className="pointer-events-none absolute inset-x-4 top-[max(66px,calc(env(safe-area-inset-top,12px)+56px))] z-20 mx-auto max-w-[620px]">
          <LiquidGlassSurface
            variant="island"
            tone="dark"
            radius={Radii.island}
            floating
            className="pointer-events-auto flex flex-wrap items-center justify-between gap-2.5 px-3.5 py-2.5"
          >
            <div className="flex min-w-0 flex-1 items-center gap-2.5">
              <span
                aria-hidden="true"
                className="size-2.5 shrink-0 rounded-full bg-[#0A84FF] shadow-[0_0_10px_#0A84FF]"
              />
              <div className="min-w-0 flex-1">
                <p className="m-0 truncate text-[12.5px] font-semibold text-white">
                  {isUserInitiatedTakeover
                    ? t('browser.userControlBannerTitle')
                    : pendingTakeover.reason || t('browser.takeoverTitle')}
                </p>
                {(isUserInitiatedTakeover
                  ? pendingTakeover.instructions || t('browser.userControlBannerDesc')
                  : pendingTakeover.instructions) ? (
                  <p className="m-0 mt-0.5 truncate text-[11.5px] text-white/75">
                    {isUserInitiatedTakeover
                      ? pendingTakeover.instructions || t('browser.userControlBannerDesc')
                      : pendingTakeover.instructions}
                  </p>
                ) : null}
              </div>
            </div>
            <div className="flex shrink-0 items-center gap-1.5">
              {isUserInitiatedTakeover ? (
                <>
                  <button
                    type="button"
                    disabled={resolvingTakeover}
                    onClick={() => void handleResolveTakeover('completed', false)}
                    className="yuki-pressable h-8 rounded-full border-0 bg-white/14 px-3 text-[12px] font-medium text-white disabled:opacity-50"
                  >
                    {t('browser.releaseOnly')}
                  </button>
                  <button
                    type="button"
                    disabled={resolvingTakeover}
                    onClick={() => void handleResolveTakeover('completed', true)}
                    className="yuki-pressable h-8 rounded-full border-0 bg-[#0A84FF] px-3.5 text-[12px] font-semibold text-white disabled:opacity-50"
                  >
                    {t('browser.handBackResume')}
                  </button>
                </>
              ) : (
                <>
                  <button
                    type="button"
                    disabled={resolvingTakeover}
                    onClick={() => void handleResolveTakeover('cancelled')}
                    className="yuki-pressable h-8 rounded-full border-0 bg-white/14 px-3 text-[12px] font-medium text-white disabled:opacity-50"
                  >
                    {t('browser.takeoverCancel')}
                  </button>
                  <button
                    type="button"
                    disabled={resolvingTakeover}
                    onClick={() => void handleResolveTakeover('completed')}
                    className="yuki-pressable h-8 rounded-full border-0 bg-[#30D158] px-3.5 text-[12px] font-semibold text-black disabled:opacity-50"
                  >
                    {t('browser.takeoverComplete')}
                  </button>
                </>
              )}
            </div>
          </LiquidGlassSurface>
        </div>
      ) : null}

      {/* RFB Canvas Stage */}
      <div
        className="relative min-h-0 flex-1 bg-[#09090b]"
        onPointerDownCapture={() => {
          if (phase === 'connected' && !hasControl) {
            notifyWatchMode();
          }
        }}
      >
        <div ref={stageRef} className="size-full" />

        {/* Luminous inset viewport border when interactive control belongs to the user */}
        <div
          aria-hidden="true"
          className={cn(
            'pointer-events-none absolute inset-0 z-10 transition-opacity duration-200 motion-reduce:transition-none',
            hasControl && phase === 'connected'
              ? 'opacity-100 shadow-[inset_0_0_0_3px_#0A84FF,inset_0_0_32px_rgba(10,132,255,0.42)] forced-colors:outline forced-colors:outline-2 forced-colors:outline-offset-[-2px]'
              : 'opacity-0',
          )}
        />

        {phase !== 'connected' ? (
          <div className="absolute inset-0 flex flex-col items-center justify-center gap-3.5 bg-[#09090b]/92 px-6 text-center">
            {phase === 'error' ? (
              <>
                <p className="max-w-[360px] text-[13.5px] text-white/85">
                  {errorMsg || t('assistant.browserFailed')}
                </p>
                <button
                  type="button"
                  onClick={() => {
                    reconnectCountRef.current = 0;
                    setPhase('starting');
                    setErrorMsg(null);
                    setAttempt((n) => n + 1);
                  }}
                  className="yuki-pressable flex h-[44px] items-center gap-2 border-0 bg-[#0066D6] px-5 text-[13px] font-semibold text-white"
                  style={{ borderRadius: Radii.control }}
                >
                  <AppIcon name="refresh" size={16} color="#FFFFFF" />
                  <span>{t('common.retry')}</span>
                </button>
              </>
            ) : (
              <>
                <Loader2 className="size-6 animate-spin text-[#409CFF]" aria-hidden="true" />
                <p className="text-[13px] text-white/75">
                  {phase === 'starting'
                    ? t('browser.startingSandbox')
                    : phase === 'reconnecting'
                      ? t('browser.reconnecting')
                      : t('browser.connectingRfb')}
                </p>
              </>
            )}
          </div>
        ) : null}
      </div>

      {/* Optional Floating UTF-8/CJK Text Bar */}
      {textBarOpen && hasControl ? (
        <div className="absolute inset-x-4 bottom-[max(16px,env(safe-area-inset-bottom,16px))] z-20 mx-auto max-w-[560px]">
          <LiquidGlassSurface
            variant="island"
            tone="dark"
            radius={Radii.island}
            floating
            className="p-2"
          >
            <form onSubmit={handleInjectSubmit} className="flex items-center gap-2">
              <input
                type="text"
                value={injectInput}
                onChange={(e) => setInjectInput(e.target.value)}
                placeholder={t('chat.placeholder')}
                aria-label={t('chat.placeholder')}
                autoFocus
                className="h-9 min-w-0 flex-1 rounded-[14px] border-0 bg-white/10 px-3 text-[13px] text-white placeholder:text-white/60"
              />
              <button
                type="submit"
                disabled={!injectInput}
                className="yuki-pressable flex h-9 items-center gap-1.5 rounded-[14px] border-0 bg-[#0066D6] px-3.5 text-[12.5px] font-semibold text-white disabled:opacity-45"
              >
                <AppIcon name="send" size={15} color="#FFFFFF" />
                <span>{t('assistant.send')}</span>
              </button>
            </form>
          </LiquidGlassSurface>
        </div>
      ) : null}

      <GlassConfirmModal
        visible={pauseOpen}
        title={t('browser.pauseConfirmTitle')}
        message={t('browser.pauseConfirmBody')}
        confirmText={t('browser.pauseSave')}
        danger={false}
        loading={pausing}
        onConfirm={() => void handlePauseSandbox()}
        onCancel={() => setPauseOpen(false)}
      />
    </div>
  );
}
