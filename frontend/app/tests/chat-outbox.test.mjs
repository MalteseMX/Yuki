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
      client_msg_id: 'm3',
      assistant_id: 'a1',
      content_text: 'third',
      parts: [{ type: 'text', text: 'third' }],
      status: 'failed',
      retryable: true,
      created_at: '2026-12-10T10:00:03.000Z',
    },
    {
      client_msg_id: 'm2',
      assistant_id: 'a1',
      content_text: 'non-retryable',
      parts: [{ type: 'text', text: 'non-retryable' }],
      status: 'failed',
      retryable: false,
      created_at: '2026-12-10T10:00:02.000Z',
    },
    {
      client_msg_id: 'm1',
      assistant_id: 'a1',
      content_text: 'first',
      parts: [{ type: 'text', text: 'first' }],
      status: 'pending',
      retryable: true,
      created_at: '2026-12-10T10:00:01.000Z',
    },
  ]);

  assert.deepEqual(
    candidates.map((c) => c.client_msg_id),
    ['m1', 'm3'],
  );
});

test('outboxRecordToOptimisticMessage restores reply_to_seq, parts, and failed flag', () => {
  const msg = outboxRecordToOptimisticMessage(
    {
      client_msg_id: 'm-abc',
      assistant_id: 'a1',
      content_text: 'hello offline',
      parts: [{ type: 'text', text: 'hello offline' }],
      reply_to_seq: 42,
      status: 'failed',
      retryable: true,
      created_at: '2026-12-10T10:00:00.000Z',
    },
    'u1',
  );

  assert.equal(msg.id, 'm-abc');
  assert.equal(msg.client_msg_id, 'm-abc');
  assert.equal(msg.reply_to_seq, 42);
  assert.equal(msg._optimistic, true);
  assert.equal(msg._failed, true);
});
