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
        { assistant_id: 'a', last_seq: 6, messages: [{ seq: 4 }, { seq: 5 }] },
        { assistant_id: 'b', last_seq: 2, messages: [{ seq: 2 }] },
      ] };
    }
    return { deltas: [
      { assistant_id: 'a', last_seq: 9, messages: [{ seq: 6 }] },
      { assistant_id: 'b', last_seq: 3, messages: [{ seq: 3 }] },
    ] };
  }, (page) => applied.push(page.map((delta) => [delta.assistant_id, delta.messages.at(-1).seq])), () => true);

  assert.deepEqual(requests, [{ a: 3, b: 1 }, { a: 5, b: 2 }]);
  assert.deepEqual(applied, [[['a', 5], ['b', 2]], [['a', 6]]]);
});

test('in-flight responses are ignored after the account changes', async () => {
  let current = true;
  await syncChatDeltaPages({ a: 1 }, async () => {
    current = false;
    return { deltas: [{ assistant_id: 'a', last_seq: 2, messages: [{ seq: 2 }] }] };
  }, () => assert.fail('stale account response was applied'), () => current);
});
