import assert from 'node:assert/strict';
import test from 'node:test';
import { chatSyncCursor, syncChatDeltaPages } from '../src/lib/chat-delta-sync.ts';

test('the cursor stops before a gap and ignores local placeholders', () => {
  assert.equal(chatSyncCursor([
    { seq: 3 }, { seq: 4 }, { seq: 5, _optimistic: true }, { seq: 7 },
  ], 7), 4);
  assert.equal(chatSyncCursor([], 7), 7);
});

test('catch-up advances each cursor to the last delivered message', async () => {
  const requests = [];
  const applied = [];
  await syncChatDeltaPages({ a: 3, b: 1 }, async (cursors) => {
    requests.push({ ...cursors });
    if (requests.length === 1) {
      return { deltas: [
        { assistantId: 'a', lastSeq: 6, messages: [{ seq: 4 }, { seq: 5 }] },
        { assistantId: 'b', lastSeq: 2, messages: [{ seq: 2 }] },
      ] };
    }
    return { deltas: [
      { assistantId: 'a', lastSeq: 9, messages: [{ seq: 6 }] },
      { assistantId: 'b', lastSeq: 3, messages: [{ seq: 3 }] },
    ] };
  }, (page) => applied.push(page.map((delta) => [delta.assistantId, delta.messages.at(-1).seq])), () => true);

  assert.deepEqual(requests, [{ a: 3, b: 1 }, { a: 5, b: 2 }]);
  assert.deepEqual(applied, [[['a', 5], ['b', 2]], [['a', 6]]]);
});

test('in-flight responses are ignored after the account changes', async () => {
  let current = true;
  await syncChatDeltaPages({ a: 1 }, async () => {
    current = false;
    return { deltas: [{ assistantId: 'a', lastSeq: 2, messages: [{ seq: 2 }] }] };
  }, () => assert.fail('stale account response was applied'), () => current);
});
