import type { Message, MessagePart } from './types/api';

export interface OutboxRecord {
  client_msg_id: string;
  assistant_id: string;
  content_text: string;
  parts: MessagePart[];
  reply_to_seq?: number | null;
  status: 'pending' | 'failed';
  retryable: boolean;
  error_text?: string | null;
  created_at: string;
}

/**
 * Classifies whether a message send error should be automatically retried
 * when connectivity recovers (network loss, timeout, 408, 429, 5xx).
 * Permanent client/policy rejections (400, 401, 402 credits, 403 frozen/forbidden,
 * 404, 413 payload too large) stay failed until the user manually retries or discards.
 */
export function isRetryableSendError(err: unknown): boolean {
  if (!err || typeof err !== 'object') return true;
  const status = (err as { status?: unknown }).status;
  if (typeof status !== 'number') return true;
  if (status === 0 || status === 408 || status === 429 || status >= 500) {
    return true;
  }
  return false;
}

/**
 * Converts a persisted outbox record into an optimistic Message displayed in the timeline.
 */
export function outboxRecordToOptimisticMessage(rec: OutboxRecord, userId: string): Message {
  return {
    id: rec.client_msg_id,
    user_id: userId,
    assistant_id: rec.assistant_id,
    seq: 0,
    client_msg_id: rec.client_msg_id,
    role: 'user',
    sender_type: 'user',
    content_text: rec.content_text,
    parts: rec.parts.length > 0 ? rec.parts : [{ type: 'text', text: rec.content_text }],
    reply_to_seq: rec.reply_to_seq ?? null,
    created_at: rec.created_at,
    updated_at: rec.created_at,
    _optimistic: true,
    _failed: rec.status === 'failed',
  };
}

/**
 * Returns retryable outbox items sorted strictly in FIFO creation order.
 */
export function selectAutoRetryCandidates(records: OutboxRecord[]): OutboxRecord[] {
  return records
    .filter((rec) => rec.retryable)
    .sort((a, b) => new Date(a.created_at).getTime() - new Date(b.created_at).getTime());
}
