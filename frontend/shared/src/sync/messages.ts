import type { Assistant, Message } from '../types/api.ts';

export function mergeMessages(existing: Message[], incoming: Message[]): Message[] {
  const byKey = new Map<string, Message>();
  for (const msg of existing) {
    const key = msg.clientMsgId ? `cid:${msg.clientMsgId}` : `id:${msg.id}`;
    byKey.set(key, msg);
  }
  for (const msg of incoming) {
    const key = msg.clientMsgId ? `cid:${msg.clientMsgId}` : `id:${msg.id}`;
    byKey.set(key, msg);
  }
  return Array.from(byKey.values()).sort((a, b) => {
    const aConfirmed = !a._optimistic && a.seq > 0;
    const bConfirmed = !b._optimistic && b.seq > 0;
    if (aConfirmed && bConfirmed) {
      if (a.seq !== b.seq) return a.seq - b.seq;
      return new Date(a.createdAt).getTime() - new Date(b.createdAt).getTime();
    }
    if (aConfirmed !== bConfirmed) {
      return aConfirmed ? -1 : 1;
    }
    return new Date(a.createdAt).getTime() - new Date(b.createdAt).getTime();
  });
}

export function sortAssistants(list: Assistant[]): Assistant[] {
  return [...list].sort((a, b) => {
    if (a.pinned !== b.pinned) return a.pinned ? -1 : 1;
    const tA = a.lastMessageAt ? new Date(a.lastMessageAt).getTime() : new Date(a.createdAt).getTime();
    const tB = b.lastMessageAt ? new Date(b.lastMessageAt).getTime() : new Date(b.createdAt).getTime();
    return tB - tA;
  });
}
