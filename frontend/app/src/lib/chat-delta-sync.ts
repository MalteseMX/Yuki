import type { AssistantDelta, Message } from '@/lib/types/api';

export function chatSyncCursor(messages: Message[], serverSeq: number): number {
  let cursor: number | undefined;
  for (const message of messages) {
    if (message._optimistic || message._failed || message.seq <= 0) continue;
    if (cursor !== undefined && message.seq > cursor + 1) break;
    cursor = Math.max(cursor ?? message.seq, message.seq);
  }
  return Math.min(cursor ?? serverSeq, serverSeq);
}

export async function syncChatDeltaPages(
  initialCursors: Record<string, number>,
  fetchPage: (cursors: Record<string, number>) => Promise<{ deltas: AssistantDelta[] }>,
  applyPage: (deltas: AssistantDelta[]) => void,
  isCurrent: () => boolean,
): Promise<void> {
  const cursors = { ...initialCursors };
  const remaining = new Map<string, number>();
  let firstPage = true;
  while (isCurrent()) {
    const response = await fetchPage(cursors);
    if (!isCurrent()) return;
    const page: AssistantDelta[] = [];
    const requested = new Set(remaining.keys());
    for (const delta of response.deltas ?? []) {
      const id = delta.assistant_id;
      if (!firstPage && !requested.delete(id)) continue;

      const target = remaining.get(id) ?? delta.last_seq;
      const previous = cursors[id] ?? 0;
      const last = delta.messages?.at(-1)?.seq ?? previous;
      cursors[id] = last;
      if (last > previous && last < target) {
        remaining.set(id, target);
      } else {
        remaining.delete(id);
      }
      page.push(delta);
    }
    for (const id of requested) remaining.delete(id);
    if (page.length > 0) applyPage(page);
    if (remaining.size === 0) return;
    firstPage = false;
  }
}
