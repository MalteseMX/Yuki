import {
  extractSearchSnippet,
  type Assistant,
  type ChatDraft,
  type Message,
  type MessageSearchHit,
  type OutboxRecord,
} from '@yuki/core';

export const DEFAULT_LOCAL_PAGE_SIZE = 50;

const DB_VERSION = 1;
const STORE_ASSISTANTS = 'assistants';
const STORE_MESSAGES = 'messages';
const STORE_DRAFTS = 'drafts';
const STORE_OUTBOX = 'outbox';

interface HydratedChatData {
  assistants: Assistant[];
  messagesByAssistant: Record<string, Message[]>;
  draftsByAssistant: Record<string, ChatDraft>;
  outbox: OutboxRecord[];
}

interface StoredDraft extends ChatDraft {
  assistantId: string;
}

let activeUserId: string | null = null;
let dbPromise: Promise<IDBDatabase | null> | null = null;

function openUserDb(userId: string): Promise<IDBDatabase | null> {
  if (typeof indexedDB === 'undefined') return Promise.resolve(null);
  if (activeUserId === userId && dbPromise) return dbPromise;

  activeUserId = userId;
  dbPromise = new Promise((resolve) => {
    try {
      const req = indexedDB.open(`yuki_web_chat_${userId}`, DB_VERSION);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains(STORE_ASSISTANTS)) {
          db.createObjectStore(STORE_ASSISTANTS, { keyPath: 'id' });
        }
        if (!db.objectStoreNames.contains(STORE_MESSAGES)) {
          const msgStore = db.createObjectStore(STORE_MESSAGES, { keyPath: 'id' });
          msgStore.createIndex('by_assistant_seq', ['assistantId', 'seq'], { unique: false });
        }
        if (!db.objectStoreNames.contains(STORE_DRAFTS)) {
          db.createObjectStore(STORE_DRAFTS, { keyPath: 'assistantId' });
        }
        if (!db.objectStoreNames.contains(STORE_OUTBOX)) {
          db.createObjectStore(STORE_OUTBOX, { keyPath: 'clientMsgId' });
        }
      };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => resolve(null);
    } catch {
      resolve(null);
    }
  });
  return dbPromise;
}

function reqToPromise<T>(req: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

function txDone(tx: IDBTransaction): Promise<void> {
  return new Promise((resolve, reject) => {
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
    tx.onabort = () => reject(tx.error);
  });
}

export function closeUserChatDB(): void {
  if (dbPromise) {
    void dbPromise.then((db) => db?.close());
  }
  dbPromise = null;
  activeUserId = null;
}

export async function hydrateChatDB(userId: string): Promise<HydratedChatData> {
  const empty: HydratedChatData = {
    assistants: [],
    messagesByAssistant: {},
    draftsByAssistant: {},
    outbox: [],
  };
  const db = await openUserDb(userId);
  if (!db) return empty;
  try {
    const tx = db.transaction([STORE_ASSISTANTS, STORE_MESSAGES, STORE_DRAFTS, STORE_OUTBOX], 'readonly');
    const [assistants, allMsgs, drafts, outbox] = await Promise.all([
      reqToPromise(tx.objectStore(STORE_ASSISTANTS).getAll()) as Promise<Assistant[]>,
      reqToPromise(tx.objectStore(STORE_MESSAGES).getAll()) as Promise<Message[]>,
      reqToPromise(tx.objectStore(STORE_DRAFTS).getAll()) as Promise<StoredDraft[]>,
      reqToPromise(tx.objectStore(STORE_OUTBOX).getAll()) as Promise<OutboxRecord[]>,
    ]);

    const grouped = new Map<string, Message[]>();
    for (const msg of allMsgs) {
      const list = grouped.get(msg.assistantId);
      if (list) list.push(msg);
      else grouped.set(msg.assistantId, [msg]);
    }
    const messagesByAssistant: Record<string, Message[]> = {};
    for (const [aid, list] of grouped.entries()) {
      list.sort((a, b) => a.seq - b.seq);
      messagesByAssistant[aid] = list.slice(-DEFAULT_LOCAL_PAGE_SIZE);
    }

    const draftsByAssistant: Record<string, ChatDraft> = {};
    for (const d of drafts) {
      draftsByAssistant[d.assistantId] = {
        text: d.text,
        attachments: d.attachments,
        replyToSeq: d.replyToSeq ?? null,
        updatedAt: d.updatedAt,
      };
    }

    return { assistants, messagesByAssistant, draftsByAssistant, outbox };
  } catch {
    return empty;
  }
}

export async function saveAssistantsToDB(userId: string, assistants: Assistant[]): Promise<void> {
  const db = await openUserDb(userId);
  if (!db) return;
  try {
    const tx = db.transaction(STORE_ASSISTANTS, 'readwrite');
    const store = tx.objectStore(STORE_ASSISTANTS);
    store.clear();
    for (const a of assistants) store.put(a);
    await txDone(tx);
  } catch {
    // ignore
  }
}

export async function deleteAssistantFromDB(userId: string, assistantId: string): Promise<void> {
  const db = await openUserDb(userId);
  if (!db) return;
  try {
    const tx = db.transaction([STORE_ASSISTANTS, STORE_MESSAGES, STORE_DRAFTS, STORE_OUTBOX], 'readwrite');
    tx.objectStore(STORE_ASSISTANTS).delete(assistantId);
    tx.objectStore(STORE_DRAFTS).delete(assistantId);
    const msgIndex = tx.objectStore(STORE_MESSAGES).index('by_assistant_seq');
    const keys = (await reqToPromise(
      msgIndex.getAllKeys(IDBKeyRange.bound([assistantId, -Infinity], [assistantId, Infinity])),
    )) as IDBValidKey[];
    const msgStore = tx.objectStore(STORE_MESSAGES);
    for (const k of keys) msgStore.delete(k);

    const outboxStore = tx.objectStore(STORE_OUTBOX);
    const allOutbox = (await reqToPromise(outboxStore.getAll())) as OutboxRecord[];
    for (const rec of allOutbox) {
      if (rec.assistantId === assistantId) outboxStore.delete(rec.clientMsgId);
    }
    await txDone(tx);
  } catch {
    // ignore
  }
}

export async function upsertMessagesToDB(userId: string, messages: Message[]): Promise<void> {
  const confirmed = messages.filter((m) => !m._optimistic && !m._failed && m.seq > 0);
  if (confirmed.length === 0) return;
  const db = await openUserDb(userId);
  if (!db) return;
  try {
    const tx = db.transaction(STORE_MESSAGES, 'readwrite');
    const store = tx.objectStore(STORE_MESSAGES);
    for (const m of confirmed) store.put(m);
    await txDone(tx);
  } catch {
    // ignore
  }
}

export async function loadMessagesPageFromDB(
  userId: string,
  assistantId: string,
  beforeSeq?: number,
  limit = DEFAULT_LOCAL_PAGE_SIZE,
): Promise<Message[]> {
  const db = await openUserDb(userId);
  if (!db) return [];
  try {
    const tx = db.transaction(STORE_MESSAGES, 'readonly');
    const idx = tx.objectStore(STORE_MESSAGES).index('by_assistant_seq');
    const upper = beforeSeq !== undefined ? beforeSeq - 0.0001 : Infinity;
    const all = (await reqToPromise(
      idx.getAll(IDBKeyRange.bound([assistantId, 0], [assistantId, upper])),
    )) as Message[];
    all.sort((a, b) => a.seq - b.seq);
    return all.slice(-limit);
  } catch {
    return [];
  }
}

export async function loadMessagesFromSeqInDB(
  userId: string,
  assistantId: string,
  fromSeq: number,
): Promise<Message[]> {
  const db = await openUserDb(userId);
  if (!db) return [];
  try {
    const tx = db.transaction(STORE_MESSAGES, 'readonly');
    const idx = tx.objectStore(STORE_MESSAGES).index('by_assistant_seq');
    const all = (await reqToPromise(
      idx.getAll(IDBKeyRange.bound([assistantId, fromSeq], [assistantId, Infinity])),
    )) as Message[];
    all.sort((a, b) => a.seq - b.seq);
    return all;
  } catch {
    return [];
  }
}

export async function searchMessagesInDB(
  userId: string,
  query: string,
  assistantId?: string,
  limit = 40,
): Promise<MessageSearchHit[]> {
  const q = query.trim().toLowerCase();
  if (!q) return [];
  const db = await openUserDb(userId);
  if (!db) return [];
  try {
    const tx = db.transaction(STORE_MESSAGES, 'readonly');
    let pool: Message[];
    if (assistantId) {
      const idx = tx.objectStore(STORE_MESSAGES).index('by_assistant_seq');
      pool = (await reqToPromise(
        idx.getAll(IDBKeyRange.bound([assistantId, 0], [assistantId, Infinity])),
      )) as Message[];
    } else {
      pool = (await reqToPromise(tx.objectStore(STORE_MESSAGES).getAll())) as Message[];
    }
    const hits: MessageSearchHit[] = [];
    pool.sort((a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime());
    for (const msg of pool) {
      const haystack = msg.contentText || '';
      if (!haystack.toLowerCase().includes(q)) continue;
      hits.push({
        assistantId: msg.assistantId,
        seq: msg.seq,
        message: msg,
        snippet: extractSearchSnippet(haystack, query),
      });
      if (hits.length >= limit) break;
    }
    return hits;
  } catch {
    return [];
  }
}

export async function saveDraftToDB(
  userId: string,
  assistantId: string,
  draft: ChatDraft,
): Promise<void> {
  const db = await openUserDb(userId);
  if (!db) return;
  try {
    const tx = db.transaction(STORE_DRAFTS, 'readwrite');
    tx.objectStore(STORE_DRAFTS).put({ assistantId, ...draft });
    await txDone(tx);
  } catch {
    // ignore
  }
}

export async function deleteDraftFromDB(userId: string, assistantId: string): Promise<void> {
  const db = await openUserDb(userId);
  if (!db) return;
  try {
    const tx = db.transaction(STORE_DRAFTS, 'readwrite');
    tx.objectStore(STORE_DRAFTS).delete(assistantId);
    await txDone(tx);
  } catch {
    // ignore
  }
}

export async function saveOutboxMessageToDB(userId: string, rec: OutboxRecord): Promise<void> {
  const db = await openUserDb(userId);
  if (!db) return;
  try {
    const tx = db.transaction(STORE_OUTBOX, 'readwrite');
    tx.objectStore(STORE_OUTBOX).put(rec);
    await txDone(tx);
  } catch {
    // ignore
  }
}

export async function deleteOutboxMessageFromDB(
  userId: string,
  clientMsgId: string,
): Promise<void> {
  const db = await openUserDb(userId);
  if (!db) return;
  try {
    const tx = db.transaction(STORE_OUTBOX, 'readwrite');
    tx.objectStore(STORE_OUTBOX).delete(clientMsgId);
    await txDone(tx);
  } catch {
    // ignore
  }
}

export async function getWebCacheSizeBytes(): Promise<number> {
  try {
    if (typeof navigator !== 'undefined' && navigator.storage?.estimate) {
      const est = await navigator.storage.estimate();
      return est.usage ?? 0;
    }
  } catch {
    // ignore
  }
  return 0;
}

export async function clearLocalMessageCache(userId?: string): Promise<void> {
  if (!userId) return;
  const db = await openUserDb(userId);
  if (!db) return;
  try {
    const tx = db.transaction([STORE_MESSAGES], 'readwrite');
    tx.objectStore(STORE_MESSAGES).clear();
    await txDone(tx);
  } catch {
    // ignore
  }
}
