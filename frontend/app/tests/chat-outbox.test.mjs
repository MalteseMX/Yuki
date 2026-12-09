import test from 'node:test';
import assert from 'node:assert/strict';
import {
  isRetryableSendError,
  outboxRecordToOptimisticMessage,
  selectAutoRetryCandidates,
} from '../src/lib/chat-outbox.ts';

test('isRetryableSendError classifies network/5xx/429 as retryable and 4xx policy rejections as non-retryable', () => {
  assert.equal(isRetryableSendError(new Error('Network request failed')), true);
  assert.equal(isRetryableSendError({ status: 0 }), true);
  assert.equal(isRetryableSendError({ status: 408 }), true);
  assert.equal(isRetryableSendError({ status: 429 }), true);
  assert.equal(isRetryableSendError({ status: 500 }), true);
  assert.equal(isRetryableSendError({ status: 503 }), true);

  assert.equal(isRetryableSendError({ status: 400 }), false);
  assert.equal(isRetryableSendError({ status: 401 }), false);
  assert.equal(isRetryableSendError({ status: 402 }), false);
  assert.equal(isRetryableSendError({ status: 403 }), false);
  assert.equal(isRetryableSendError({ status: 404 }), false);
  assert.equal(isRetryableSendError({ status: 413 }), false);
});

test('selectAutoRetryCandidates returns only retryable items sorted FIFO by created_at', () => {
  const candidates = selectAutoRetryCandidates([
    {
      clientMsgId: 'm3',
      assistantId: 'a1',
      contentText: 'third',
      parts: [{ type: 'text', text: 'third' }],
      status: 'failed',
      retryable: true,
      createdAt: '2026-12-10T10:00:03.000Z',
    },
    {
      clientMsgId: 'm2',
      assistantId: 'a1',
      contentText: 'non-retryable',
      parts: [{ type: 'text', text: 'non-retryable' }],
      status: 'failed',
      retryable: false,
      createdAt: '2026-12-10T10:00:02.000Z',
    },
    {
      clientMsgId: 'm1',
      assistantId: 'a1',
      contentText: 'first',
      parts: [{ type: 'text', text: 'first' }],
      status: 'pending',
      retryable: true,
      createdAt: '2026-12-10T10:00:01.000Z',
    },
  ]);

  assert.deepEqual(
    candidates.map((c) => c.clientMsgId),
    ['m1', 'm3'],
  );
});

test('outboxRecordToOptimisticMessage restores reply_to_seq, parts, and failed flag', () => {
  const msg = outboxRecordToOptimisticMessage(
    {
      clientMsgId: 'm-abc',
      assistantId: 'a1',
      contentText: 'hello offline',
      parts: [{ type: 'text', text: 'hello offline' }],
      replyToSeq: 42,
      status: 'failed',
      retryable: true,
      createdAt: '2026-12-10T10:00:00.000Z',
    },
    'u1',
  );

  assert.equal(msg.id, 'm-abc');
  assert.equal(msg.clientMsgId, 'm-abc');
  assert.equal(msg.replyToSeq, 42);
  assert.equal(msg._optimistic, true);
  assert.equal(msg._failed, true);
});
