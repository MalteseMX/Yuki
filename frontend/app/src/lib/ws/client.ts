import { getWsBaseUrl } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import type { WSEnvelope } from '@/lib/types/api';

export type WsConnectionState = 'disconnected' | 'connecting' | 'connected' | 'reconnecting';

const HEARTBEAT_INTERVAL_MS = 25_000;
const PONG_TIMEOUT_MS = 10_000;

interface WsClientCallbacks {
  onEvent: (event: WSEnvelope) => void;
  onStateChange: (state: WsConnectionState) => void;
  onConnected?: (reconnected: boolean) => void;
}

export class YukiWsClient {
  private ws: WebSocket | null = null;
  private callbacks: WsClientCallbacks;
  private stopped = true;
  private connecting = false;
  private hasConnectedOnce = false;
  private retryAttempt = 0;
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private pingTimer: ReturnType<typeof setInterval> | null = null;
  private pongTimer: ReturnType<typeof setTimeout> | null = null;

  constructor(callbacks: WsClientCallbacks) {
    this.callbacks = callbacks;
  }

  start(): void {
    if (!this.stopped) return;
    this.stopped = false;
    this.retryAttempt = 0;
    void this.connect();
  }

  stop(): void {
    this.stopped = true;
    this.connecting = false;
    this.clearTimers();
    const current = this.ws;
    this.ws = null;
    if (current) {
      try {
        current.close(1000, 'client_stop');
      } catch {
        // ignore
      }
    }
    this.callbacks.onStateChange('disconnected');
  }

  /**
   * 供 `AppState` 切回前台时调用：
   * - 连接看似 OPEN 时立即发一帧 `ping` 并启动 `pong` 超时检测（识别后台静默死链）；
   * - 若当前已断线或正处于长退避等待，则立即清零退避并触发重连。
   */
  ensureAlive(): void {
    if (this.stopped) return;

    if (this.ws) {
      if (this.ws.readyState === WebSocket.OPEN) {
        this.sendPing();
        return;
      }
      if (this.ws.readyState === WebSocket.CONNECTING) {
        return;
      }
    }

    if (this.connecting) return;

    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    this.retryAttempt = 0;
    void this.connect();
  }

  sendAckRead(assistantId: string, lastReadSeq: number): void {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return;
    try {
      this.ws.send(
        JSON.stringify({
          type: 'ack_read',
          data: { assistant_id: assistantId, last_read_seq: lastReadSeq },
        }),
      );
    } catch {
      // ignore
    }
  }

  private clearPongTimer(): void {
    if (this.pongTimer) {
      clearTimeout(this.pongTimer);
      this.pongTimer = null;
    }
  }

  private clearTimers(): void {
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    if (this.pingTimer) {
      clearInterval(this.pingTimer);
      this.pingTimer = null;
    }
    this.clearPongTimer();
  }

  private sendPing(): void {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return;
    try {
      this.ws.send(JSON.stringify({ type: 'ping', data: {} }));
    } catch {
      this.forceReconnect('ping_send_failed');
      return;
    }

    if (!this.pongTimer) {
      this.pongTimer = setTimeout(() => {
        this.pongTimer = null;
        this.forceReconnect('pong_timeout');
      }, PONG_TIMEOUT_MS);
    }
  }

  private forceReconnect(reason: string): void {
    if (this.stopped) return;
    const stale = this.ws;
    this.ws = null;
    this.clearTimers();
    if (stale) {
      try {
        stale.close(4000, reason);
      } catch {
        // ignore
      }
    }
    this.scheduleReconnect();
  }

  private async connect(): Promise<void> {
    if (this.stopped || this.connecting) return;
    this.connecting = true;
    this.clearTimers();
    this.callbacks.onStateChange(this.hasConnectedOnce ? 'reconnecting' : 'connecting');

    let ticket: string;
    try {
      const issued = await yukiApi.issueWsTicket();
      ticket = issued.ticket;
    } catch {
      this.connecting = false;
      this.scheduleReconnect();
      return;
    }

    this.connecting = false;
    if (this.stopped) return;

    const url = `${getWsBaseUrl()}/api/v1/ws?ticket=${encodeURIComponent(ticket)}`;
    const socket = new WebSocket(url);
    this.ws = socket;

    socket.onopen = () => {
      if (this.stopped || this.ws !== socket) {
        try {
          socket.close();
        } catch {
          // ignore
        }
        return;
      }
      const wasReconnect = this.hasConnectedOnce;
      this.hasConnectedOnce = true;
      this.retryAttempt = 0;
      this.callbacks.onStateChange('connected');
      this.startHeartbeat();
      this.callbacks.onConnected?.(wasReconnect);
    };

    socket.onmessage = (msgEvent) => {
      if (this.ws !== socket) return;
      // 任何下行帧（pong 或业务事件）均表明连接存活，取消本次 pong 超时计时
      this.clearPongTimer();
      if (typeof msgEvent.data !== 'string') return;
      try {
        const parsed = JSON.parse(msgEvent.data) as WSEnvelope;
        if (parsed.type === 'pong') return;
        this.callbacks.onEvent(parsed);
      } catch {
        // ignore malformed frames
      }
    };

    socket.onerror = () => {
      // onclose or pong timeout handles reconnect
    };

    socket.onclose = () => {
      if (this.ws !== socket) {
        return;
      }
      this.ws = null;
      this.clearTimers();
      if (!this.stopped) {
        this.scheduleReconnect();
      }
    };
  }

  private startHeartbeat(): void {
    if (this.pingTimer) clearInterval(this.pingTimer);
    this.pingTimer = setInterval(() => {
      this.sendPing();
    }, HEARTBEAT_INTERVAL_MS);
  }

  private scheduleReconnect(): void {
    if (this.stopped) return;
    if (this.reconnectTimer) return;
    this.callbacks.onStateChange('reconnecting');
    const delayMs = Math.min(15_000, 1000 * Math.pow(1.7, this.retryAttempt));
    this.retryAttempt += 1;
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      void this.connect();
    }, delayMs);
  }
}
