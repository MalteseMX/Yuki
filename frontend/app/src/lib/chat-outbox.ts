import type { Message, MessagePart } from './types/api';

export interface OutboxRecord {
  clientMsgId: string;
  assistantId: string;
  contentText: string;
  parts: MessagePart[];
  replyToSeq?: number | null;
  status: 'pending' | 'failed';
  retryable: boolean;
  errorText?: string | null;
  createdAt: string;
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
    id: rec.clientMsgId,
    userId,
    assistantId: rec.assistantId,
    seq: 0,
    clientMsgId: rec.clientMsgId,
    role: 'user',
    senderType: 'user',
    contentText: rec.contentText,
    parts: rec.parts.length > 0 ? rec.parts : [{ type: 'text', text: rec.contentText }],
    replyToSeq: rec.replyToSeq ?? null,
    createdAt: rec.createdAt,
    updatedAt: rec.createdAt,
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
    .sort((a, b) => new Date(a.createdAt).getTime() - new Date(b.createdAt).getTime());
}
