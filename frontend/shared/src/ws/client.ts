import type { WSEnvelope } from '../types/api.ts';

export type WsConnectionState = 'disconnected' | 'connecting' | 'connected' | 'reconnecting';

const HEARTBEAT_INTERVAL_MS = 25_000;
const PONG_TIMEOUT_MS = 10_000;

export interface YukiWsClientOptions {
  getWsBaseUrl: () => string;
  issueWsTicket: () => Promise<{ ticket: string; expiresAt: string }>;
  onEvent: (event: WSEnvelope) => void;
  onStateChange: (state: WsConnectionState) => void;
  onConnected?: (reconnected: boolean) => void;
}

export class YukiWsClient {
  private ws: WebSocket | null = null;
  private readonly options: YukiWsClientOptions;
  private stopped = true;
  private connecting = false;
  private hasConnectedOnce = false;
  private retryAttempt = 0;
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private pingTimer: ReturnType<typeof setInterval> | null = null;
  private pongTimer: ReturnType<typeof setTimeout> | null = null;

  constructor(options: YukiWsClientOptions) {
    this.options = options;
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
    this.options.onStateChange('disconnected');
  }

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
      this.ws.send(JSON.stringify({ type: 'ack_read', data: { assistantId, lastReadSeq } }));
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
    this.options.onStateChange(this.hasConnectedOnce ? 'reconnecting' : 'connecting');

    let ticket: string;
    try {
      const issued = await this.options.issueWsTicket();
      ticket = issued.ticket;
    } catch {
      this.connecting = false;
      this.scheduleReconnect();
      return;
    }

    this.connecting = false;
    if (this.stopped) return;

    const url = `${this.options.getWsBaseUrl()}/api/v1/ws?ticket=${encodeURIComponent(ticket)}`;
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
      this.options.onStateChange('connected');
      this.startHeartbeat();
      this.options.onConnected?.(wasReconnect);
    };

    socket.onmessage = (msgEvent) => {
      if (this.ws !== socket) return;
      this.clearPongTimer();
      if (typeof msgEvent.data !== 'string') return;
      try {
        const parsed = JSON.parse(msgEvent.data) as WSEnvelope;
        if (parsed.type === 'pong') return;
        this.options.onEvent(parsed);
      } catch {
        // ignore
      }
    };

    socket.onerror = () => {
      // handled by onclose / pong timeout
    };

    socket.onclose = () => {
      if (this.ws !== socket) return;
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
    if (this.stopped || this.reconnectTimer) return;
    this.options.onStateChange('reconnecting');
    const delayMs = Math.min(15_000, 1000 * Math.pow(1.7, this.retryAttempt));
    this.retryAttempt += 1;
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      void this.connect();
    }, delayMs);
  }
}
