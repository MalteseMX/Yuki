import { getAccessToken } from './api';

export interface SseFrame {
  id: string | null;
  event: string;
  data: string;
}

/**
 * Incremental SSE parser splitting raw chunks into complete event frames.
 */
export function parseSseChunk(
  buffer: string,
  chunk: string,
  onFrame: (frame: SseFrame) => void,
): string {
  const combined = (buffer + chunk).replace(/\r\n/g, '\n');
  const blocks = combined.split('\n\n');
  const remainder = blocks.pop() ?? '';

  for (const block of blocks) {
    if (!block.trim()) continue;
    let id: string | null = null;
    let event = 'message';
    const dataLines: string[] = [];

    for (const line of block.split('\n')) {
      if (line.startsWith(':')) continue; // keepalive comment
      const colonIdx = line.indexOf(':');
      const field = colonIdx === -1 ? line : line.slice(0, colonIdx);
      let value = colonIdx === -1 ? '' : line.slice(colonIdx + 1);
      if (value.startsWith(' ')) value = value.slice(1);

      if (field === 'id') id = value;
      else if (field === 'event') event = value;
      else if (field === 'data') dataLines.push(value);
    }

    if (dataLines.length > 0 || event !== 'message') {
      onFrame({ id, event, data: dataLines.join('\n') });
    }
  }
  return remainder;
}

export interface StreamOptions {
  url: string;
  initialLastEventId?: string | null;
  autoReconnect?: boolean;
  onFrame: (frame: SseFrame) => void;
  onError?: (err: Error) => void;
  onClose?: () => void;
}

/**
 * Fetch-based HTTP SSE client supporting Bearer Authorization and lossless {@code Last-Event-ID} resume.
 */
export function subscribeSse(options: StreamOptions): () => void {
  const controller = new AbortController();
  let lastEventId = options.initialLastEventId ?? null;
  let stopped = false;

  const run = async () => {
    let attempt = 0;
    while (!stopped) {
      try {
        const headers: Record<string, string> = {
          Accept: 'text/event-stream',
        };
        const token = getAccessToken();
        if (token) headers.Authorization = `Bearer ${token}`;
        if (lastEventId) headers['Last-Event-ID'] = lastEventId;

        const res = await fetch(options.url, {
          method: 'GET',
          headers,
          signal: controller.signal,
        });
        if (!res.ok || !res.body) {
          throw new Error(`SSE connection failed (${res.status})`);
        }

        attempt = 0;
        const reader = res.body.getReader();
        const decoder = new TextDecoder();
        let buffer = '';

        while (!stopped) {
          const { value, done } = await reader.read();
          if (done) break;
          buffer = parseSseChunk(buffer, decoder.decode(value, { stream: true }), (frame) => {
            if (frame.id) lastEventId = frame.id;
            options.onFrame(frame);
            if (frame.event === 'run.completed') {
              stopped = true;
            }
          });
        }

        if (!options.autoReconnect || stopped) {
          options.onClose?.();
          return;
        }
      } catch (err) {
        if (stopped || controller.signal.aborted) {
          options.onClose?.();
          return;
        }
        options.onError?.(err instanceof Error ? err : new Error(String(err)));
        if (!options.autoReconnect) {
          options.onClose?.();
          return;
        }
        attempt++;
        const delayMs = Math.min(8000, 600 * Math.pow(2, Math.min(attempt, 4)));
        await new Promise((r) => setTimeout(r, delayMs));
      }
    }
  };

  void run();
  return () => {
    stopped = true;
    controller.abort();
  };
}
