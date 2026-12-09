import AsyncStorage from '@react-native-async-storage/async-storage';
import * as SQLite from 'expo-sqlite';
import { Platform } from 'react-native';
import type { Assistant, Message, MessagePart } from '@/lib/types/api';
import type { OutboxRecord } from '@/lib/chat-outbox';
import { buildFts5Query, escapeSqlLikePattern, extractSearchSnippet } from '@/lib/chat-search';

const LEGACY_CACHE_PREFIX = 'yuki_chat_cache_v1:';
const HEX_64_RE = /^[0-9a-fA-F]{64}$/;

export const DEFAULT_LOCAL_PAGE_SIZE = 40;

export interface DraftAttachment {
  assetId: string;
  type: 'image' | 'file';
  filename: string;
  mimeType: string;
  localUri?: string;
  width?: number;
  height?: number;
}

export interface ChatDraft {
  assistant_id: string;
  text: string;
  attachments: DraftAttachment[];
  reply_to_seq?: number | null;
  updated_at: string;
}

export interface MessageSearchHit {
  assistant_id: string;
  seq: number;
  message: Message;
  snippet: string;
}

export interface HydratedChatDB {
  assistants: Assistant[];
  messagesByAssistant: Record<string, Message[]>;
  outbox: OutboxRecord[];
  draftsByAssistant: Record<string, ChatDraft>;
}

let activeDb: SQLite.SQLiteDatabase | null = null;
let activeUserId: string | null = null;
let activeHexKey: string | null = null;
let fts5Available = false;
let legacyCleaned = false;
let opQueue: Promise<unknown> = Promise.resolve();

function enqueue<T>(task: () => Promise<T>): Promise<T> {
  const next = opQueue.then(task, task);
  opQueue = next.then(
    () => undefined,
    () => undefined,
  );
  return next;
}

/**
 * Deterministic 64-bit hex digest of userId for safe, collision-resistant SQLite filenames.
 */
function hashUserId(userId: string): string {
  let h1 = 0xdeadbeef ^ userId.length;
  let h2 = 0x41c6ce57 ^ userId.length;
  for (let i = 0; i < userId.length; i += 1) {
    const ch = userId.charCodeAt(i);
    h1 = Math.imul(h1 ^ ch, 2654435761);
    h2 = Math.imul(h2 ^ ch, 1597334677);
  }
  h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507) ^ Math.imul(h2 ^ (h2 >>> 13), 3266489909);
  h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507) ^ Math.imul(h1 ^ (h1 >>> 13), 3266489909);
  const hi = (h2 >>> 0).toString(16).padStart(8, '0');
  const lo = (h1 >>> 0).toString(16).padStart(8, '0');
  return `${hi}${lo}`;
}

function databaseNameForUser(userId: string): string {
  return `yuki_chat_${hashUserId(userId)}.db`;
}

function sanitizeAssistant(item: Assistant): Assistant {
  return {
    ...item,
    // 瞬时在线/输入中状态不持久化，避免冷启动卡在旧状态
    status: 'idle',
  };
}

function sanitizeConfirmedMessages(messages: Message[]): Message[] {
  return messages.filter(
    (msg) => !msg._optimistic && !msg._failed && typeof msg.seq === 'number' && msg.seq > 0,
  );
}

async function cleanupLegacyAsyncStorageCache(): Promise<void> {
  if (legacyCleaned) return;
  legacyCleaned = true;
  try {
    const allKeys = await AsyncStorage.getAllKeys();
    const legacyKeys = allKeys.filter((k) => k.startsWith(LEGACY_CACHE_PREFIX));
    if (legacyKeys.length > 0) {
      await AsyncStorage.multiRemove(legacyKeys);
    }
  } catch {
    // ignore cleanup failures
  }
}

async function initSchema(db: SQLite.SQLiteDatabase): Promise<void> {
  await db.execAsync(`
    CREATE TABLE IF NOT EXISTS assistants (
      id TEXT PRIMARY KEY NOT NULL,
      pinned INTEGER NOT NULL DEFAULT 0,
      last_seq INTEGER NOT NULL DEFAULT 0,
      last_read_seq INTEGER NOT NULL DEFAULT 0,
      unread_count INTEGER NOT NULL DEFAULT 0,
      last_message_at TEXT,
      payload_json TEXT NOT NULL,
      updated_at TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS messages (
      assistant_id TEXT NOT NULL,
      seq INTEGER NOT NULL,
      id TEXT NOT NULL,
      client_msg_id TEXT,
      content_text TEXT NOT NULL DEFAULT '',
      created_at TEXT NOT NULL,
      payload_json TEXT NOT NULL,
      PRIMARY KEY (assistant_id, seq)
    );
    CREATE INDEX IF NOT EXISTS idx_messages_assistant_seq
      ON messages (assistant_id, seq DESC);
    CREATE TABLE IF NOT EXISTS sync_state (
      key TEXT PRIMARY KEY NOT NULL,
      value TEXT NOT NULL
    );
    CREATE TABLE IF NOT EXISTS outbox_messages (
      client_msg_id TEXT PRIMARY KEY NOT NULL,
      assistant_id TEXT NOT NULL,
      content_text TEXT NOT NULL,
      parts_json TEXT NOT NULL,
      reply_to_seq INTEGER,
      status TEXT NOT NULL DEFAULT 'pending',
      retryable INTEGER NOT NULL DEFAULT 1,
      error_text TEXT,
      created_at TEXT NOT NULL
    );
    CREATE INDEX IF NOT EXISTS idx_outbox_created
      ON outbox_messages (created_at ASC);
    CREATE TABLE IF NOT EXISTS drafts (
      assistant_id TEXT PRIMARY KEY NOT NULL,
      text TEXT NOT NULL DEFAULT '',
      attachments_json TEXT NOT NULL DEFAULT '[]',
      reply_to_seq INTEGER,
      updated_at TEXT NOT NULL
    );
  `);

  // Backward-compatible column addition for encrypted DBs created before full-text search
  try {
    await db.execAsync("ALTER TABLE messages ADD COLUMN content_text TEXT NOT NULL DEFAULT '';");
  } catch {
    // Column already exists
  }

  // Enable SQLite FTS5 virtual table when compiled with enableFTS: true
  try {
    await db.execAsync(
      "CREATE VIRTUAL TABLE IF NOT EXISTS messages_fts USING fts5(assistant_id UNINDEXED, seq UNINDEXED, content_text, tokenize='unicode61');",
    );
    fts5Available = true;
  } catch {
    fts5Available = false;
  }

  // One-time backfill of content_text & FTS5 index for pre-existing messages
  try {
    const missing = await db.getAllAsync<{
      assistant_id: string;
      seq: number;
      payload_json: string;
    }>(
      "SELECT assistant_id, seq, payload_json FROM messages WHERE content_text = '' LIMIT 2000",
    );
    if (missing.length > 0) {
      await db.withTransactionAsync(async () => {
        for (const row of missing) {
          try {
            const parsed = JSON.parse(row.payload_json) as Message;
            const text = (parsed?.content_text ?? '').trim();
            if (!text) continue;
            await db.runAsync(
              'UPDATE messages SET content_text = ? WHERE assistant_id = ? AND seq = ?',
              [text, row.assistant_id, row.seq],
            );
            if (fts5Available) {
              await db.runAsync(
                'DELETE FROM messages_fts WHERE assistant_id = ? AND seq = ?',
                [row.assistant_id, row.seq],
              );
              await db.runAsync(
                'INSERT INTO messages_fts (assistant_id, seq, content_text) VALUES (?, ?, ?)',
                [row.assistant_id, row.seq, text],
              );
            }
          } catch {
            // skip corrupt row
          }
        }
      });
    } else if (fts5Available) {
      const ftsCount = await db.getFirstAsync<{ cnt: number }>(
        'SELECT count(*) AS cnt FROM messages_fts',
      );
      const msgCount = await db.getFirstAsync<{ cnt: number }>(
        "SELECT count(*) AS cnt FROM messages WHERE content_text != ''",
      );
      if ((ftsCount?.cnt ?? 0) === 0 && (msgCount?.cnt ?? 0) > 0) {
        await db.execAsync(
          "INSERT INTO messages_fts (assistant_id, seq, content_text) SELECT assistant_id, seq, content_text FROM messages WHERE content_text != '';",
        );
      }
    }
  } catch {
    // ignore backfill errors
  }
}

async function openEncryptedHandle(
  dbName: string,
  hexKey: string,
): Promise<SQLite.SQLiteDatabase> {
  const openAndKey = async (): Promise<SQLite.SQLiteDatabase> => {
    const db = await SQLite.openDatabaseAsync(dbName);
    // SQLCipher requires PRAGMA key to be the very first statement executed on the handle.
    await db.execAsync(`PRAGMA key = "x'${hexKey}'";`);
    await db.execAsync('PRAGMA journal_mode = WAL;');
    await db.execAsync('PRAGMA foreign_keys = ON;');
    // Verify the key can actually decrypt existing pages (triggers error on corrupt/unencrypted DB).
    await db.getFirstAsync<{ cnt: number }>('SELECT count(*) AS cnt FROM sqlite_master;');
    await initSchema(db);
    return db;
  };

  try {
    return await openAndKey();
  } catch {
    // If the file on disk is corrupt or was created with an incompatible unencrypted header,
    // recreate a clean encrypted database file so the user is never stuck.
    try {
      await SQLite.deleteDatabaseAsync(dbName);
    } catch {
      // ignore delete errors
    }
    return openAndKey();
  }
}

async function ensureOpenInternal(
  userId: string,
  hexKey: string,
): Promise<SQLite.SQLiteDatabase | null> {
  if (Platform.OS === 'web') return null;
  if (!userId || !HEX_64_RE.test(hexKey)) return null;

  if (activeDb && activeUserId === userId && activeHexKey === hexKey) {
    return activeDb;
  }

  if (activeDb) {
    try {
      await activeDb.closeAsync();
    } catch {
      // ignore close failures
    }
    activeDb = null;
    activeUserId = null;
    activeHexKey = null;
  }

  const dbName = databaseNameForUser(userId);
  const db = await openEncryptedHandle(dbName, hexKey);
  activeDb = db;
  activeUserId = userId;
  activeHexKey = hexKey;
  void cleanupLegacyAsyncStorageCache();
  return db;
}

/**
 * Closes the currently open encrypted SQLite database handle without deleting the
 * encrypted .db file on disk. Logout clears the key from SecureStore while preserving
 * encrypted history for instant unlock upon the user's next authenticated login.
 */
export function closeUserChatDB(): Promise<void> {
  return enqueue(async () => {
    if (!activeDb) {
      activeUserId = null;
      activeHexKey = null;
      return;
    }
    const handle = activeDb;
    activeDb = null;
    activeUserId = null;
    activeHexKey = null;
    try {
      await handle.closeAsync();
    } catch {
      // ignore close errors
    }
  });
}

export function hydrateChatDB(
  userId: string,
  hexKey: string,
  initialPageSize = DEFAULT_LOCAL_PAGE_SIZE,
): Promise<HydratedChatDB> {
  return enqueue(async () => {
    try {
      const db = await ensureOpenInternal(userId, hexKey);
      if (!db) {
        return { assistants: [], messagesByAssistant: {}, outbox: [], draftsByAssistant: {} };
      }

      const assistantRows = await db.getAllAsync<{ payload_json: string }>(
        'SELECT payload_json FROM assistants ORDER BY pinned DESC, COALESCE(last_message_at, updated_at) DESC',
      );
      const assistants: Assistant[] = [];
      for (const row of assistantRows) {
        try {
          const parsed = JSON.parse(row.payload_json) as Assistant;
          if (parsed && parsed.id) {
            assistants.push(sanitizeAssistant(parsed));
          }
        } catch {
          // skip corrupt row
        }
      }

      const messagesByAssistant: Record<string, Message[]> = {};
      for (const assistant of assistants) {
        const msgRows = await db.getAllAsync<{ payload_json: string }>(
          'SELECT payload_json FROM messages WHERE assistant_id = ? ORDER BY seq DESC LIMIT ?',
          [assistant.id, initialPageSize],
        );
        if (msgRows.length === 0) continue;
        const parsedMsgs: Message[] = [];
        for (let i = msgRows.length - 1; i >= 0; i -= 1) {
          try {
            const msg = JSON.parse(msgRows[i].payload_json) as Message;
            if (msg && msg.id && msg.seq > 0) {
              parsedMsgs.push(msg);
            }
          } catch {
            // skip corrupt message
          }
        }
        if (parsedMsgs.length > 0) {
          messagesByAssistant[assistant.id] = parsedMsgs;
        }
      }

      const outboxRows = await db.getAllAsync<{
        client_msg_id: string;
        assistant_id: string;
        content_text: string;
        parts_json: string;
        reply_to_seq: number | null;
        status: string;
        retryable: number;
        error_text: string | null;
        created_at: string;
      }>(
        'SELECT client_msg_id, assistant_id, content_text, parts_json, reply_to_seq, status, retryable, error_text, created_at FROM outbox_messages ORDER BY created_at ASC',
      );
      const outbox: OutboxRecord[] = [];
      for (const row of outboxRows) {
        let parts: MessagePart[] = [];
        try {
          const parsedParts = JSON.parse(row.parts_json);
          if (Array.isArray(parsedParts)) {
            parts = parsedParts as MessagePart[];
          }
        } catch {
          parts = [];
        }
        outbox.push({
          client_msg_id: row.client_msg_id,
          assistant_id: row.assistant_id,
          content_text: row.content_text,
          parts,
          reply_to_seq: row.reply_to_seq,
          status: row.status === 'failed' ? 'failed' : 'pending',
          retryable: row.retryable !== 0,
          error_text: row.error_text,
          created_at: row.created_at,
        });
      }

      const draftRows = await db.getAllAsync<{
        assistant_id: string;
        text: string;
        attachments_json: string;
        reply_to_seq: number | null;
        updated_at: string;
      }>('SELECT assistant_id, text, attachments_json, reply_to_seq, updated_at FROM drafts');
      const draftsByAssistant: Record<string, ChatDraft> = {};
      for (const row of draftRows) {
        let attachments: DraftAttachment[] = [];
        try {
          const parsedAtts = JSON.parse(row.attachments_json);
          if (Array.isArray(parsedAtts)) {
            attachments = parsedAtts as DraftAttachment[];
          }
        } catch {
          attachments = [];
        }
        if (row.text.trim().length > 0 || attachments.length > 0 || row.reply_to_seq != null) {
          draftsByAssistant[row.assistant_id] = {
            assistant_id: row.assistant_id,
            text: row.text,
            attachments,
            reply_to_seq: row.reply_to_seq,
            updated_at: row.updated_at,
          };
        }
      }

      return { assistants, messagesByAssistant, outbox, draftsByAssistant };
    } catch {
      return { assistants: [], messagesByAssistant: {}, outbox: [], draftsByAssistant: {} };
    }
  });
}

export function saveAssistantsToDB(userId: string, assistants: Assistant[]): Promise<void> {
  return enqueue(async () => {
    if (!activeDb || activeUserId !== userId) return;
    const db = activeDb;
    const clean = assistants.map(sanitizeAssistant);
    try {
      await db.withTransactionAsync(async () => {
        const existingRows = await db.getAllAsync<{ id: string }>('SELECT id FROM assistants');
        const nextIds = new Set(clean.map((a) => a.id));
        for (const row of existingRows) {
          if (!nextIds.has(row.id)) {
            await db.runAsync('DELETE FROM assistants WHERE id = ?', [row.id]);
            await db.runAsync('DELETE FROM messages WHERE assistant_id = ?', [row.id]);
            if (fts5Available) {
              await db.runAsync('DELETE FROM messages_fts WHERE assistant_id = ?', [row.id]);
            }
            await db.runAsync('DELETE FROM outbox_messages WHERE assistant_id = ?', [row.id]);
            await db.runAsync('DELETE FROM drafts WHERE assistant_id = ?', [row.id]);
          }
        }
        for (const item of clean) {
          await db.runAsync(
            `INSERT OR REPLACE INTO assistants
              (id, pinned, last_seq, last_read_seq, unread_count, last_message_at, payload_json, updated_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
            [
              item.id,
              item.pinned ? 1 : 0,
              item.last_seq ?? 0,
              item.last_read_seq ?? 0,
              item.unread_count ?? 0,
              item.last_message_at ?? null,
              JSON.stringify(item),
              item.updated_at ?? item.created_at ?? new Date().toISOString(),
            ],
          );
        }
      });
    } catch {
      // ignore storage write failures
    }
  });
}

export function upsertMessagesToDB(
  userId: string,
  assistantId: string,
  messages: Message[],
): Promise<void> {
  return enqueue(async () => {
    if (!activeDb || activeUserId !== userId || !assistantId) return;
    const confirmed = sanitizeConfirmedMessages(messages);
    if (confirmed.length === 0) return;
    const db = activeDb;
    try {
      await db.withTransactionAsync(async () => {
        for (const msg of confirmed) {
          const text = (msg.content_text ?? '').trim();
          await db.runAsync(
            `INSERT OR REPLACE INTO messages
              (assistant_id, seq, id, client_msg_id, content_text, created_at, payload_json)
             VALUES (?, ?, ?, ?, ?, ?, ?)`,
            [
              assistantId,
              msg.seq,
              msg.id,
              msg.client_msg_id ?? null,
              text,
              msg.created_at ?? new Date().toISOString(),
              JSON.stringify(msg),
            ],
          );
          if (fts5Available) {
            await db.runAsync(
              'DELETE FROM messages_fts WHERE assistant_id = ? AND seq = ?',
              [assistantId, msg.seq],
            );
            if (text.length > 0) {
              await db.runAsync(
                'INSERT INTO messages_fts (assistant_id, seq, content_text) VALUES (?, ?, ?)',
                [assistantId, msg.seq, text],
              );
            }
          }
        }
      });
    } catch {
      // ignore storage write failures
    }
  });
}

export function loadMessagesPageFromDB(
  userId: string,
  assistantId: string,
  beforeSeq?: number,
  limit = DEFAULT_LOCAL_PAGE_SIZE,
): Promise<Message[]> {
  return enqueue(async () => {
    if (!activeDb || activeUserId !== userId || !assistantId) return [];
    const db = activeDb;
    try {
      const rows =
        beforeSeq !== undefined && beforeSeq > 0
          ? await db.getAllAsync<{ payload_json: string }>(
              'SELECT payload_json FROM messages WHERE assistant_id = ? AND seq < ? ORDER BY seq DESC LIMIT ?',
              [assistantId, beforeSeq, limit],
            )
          : await db.getAllAsync<{ payload_json: string }>(
              'SELECT payload_json FROM messages WHERE assistant_id = ? ORDER BY seq DESC LIMIT ?',
              [assistantId, limit],
            );
      const result: Message[] = [];
      for (let i = rows.length - 1; i >= 0; i -= 1) {
        try {
          const msg = JSON.parse(rows[i].payload_json) as Message;
          if (msg && msg.id && msg.seq > 0) {
            result.push(msg);
          }
        } catch {
          // skip corrupt row
        }
      }
      return result;
    } catch {
      return [];
    }
  });
}

export function deleteAssistantFromDB(userId: string, assistantId: string): Promise<void> {
  return enqueue(async () => {
    if (!activeDb || activeUserId !== userId || !assistantId) return;
    const db = activeDb;
    try {
      await db.withTransactionAsync(async () => {
        await db.runAsync('DELETE FROM messages WHERE assistant_id = ?', [assistantId]);
        if (fts5Available) {
          await db.runAsync('DELETE FROM messages_fts WHERE assistant_id = ?', [assistantId]);
        }
        await db.runAsync('DELETE FROM outbox_messages WHERE assistant_id = ?', [assistantId]);
        await db.runAsync('DELETE FROM drafts WHERE assistant_id = ?', [assistantId]);
        await db.runAsync('DELETE FROM assistants WHERE id = ?', [assistantId]);
      });
    } catch {
      // ignore delete failures
    }
  });
}

export function saveOutboxMessageToDB(userId: string, record: OutboxRecord): Promise<void> {
  return enqueue(async () => {
    if (!activeDb || activeUserId !== userId || !record.client_msg_id) return;
    try {
      await activeDb.runAsync(
        `INSERT OR REPLACE INTO outbox_messages
          (client_msg_id, assistant_id, content_text, parts_json, reply_to_seq, status, retryable, error_text, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        [
          record.client_msg_id,
          record.assistant_id,
          record.content_text,
          JSON.stringify(record.parts ?? []),
          record.reply_to_seq ?? null,
          record.status,
          record.retryable ? 1 : 0,
          record.error_text ?? null,
          record.created_at,
        ],
      );
    } catch {
      // ignore outbox write failures
    }
  });
}

export function updateOutboxStatusInDB(
  userId: string,
  clientMsgId: string,
  status: 'pending' | 'failed',
  retryable: boolean,
  errorText?: string | null,
): Promise<void> {
  return enqueue(async () => {
    if (!activeDb || activeUserId !== userId || !clientMsgId) return;
    try {
      await activeDb.runAsync(
        'UPDATE outbox_messages SET status = ?, retryable = ?, error_text = ? WHERE client_msg_id = ?',
        [status, retryable ? 1 : 0, errorText ?? null, clientMsgId],
      );
    } catch {
      // ignore outbox update failures
    }
  });
}

export function deleteOutboxMessageFromDB(userId: string, clientMsgId: string): Promise<void> {
  return enqueue(async () => {
    if (!activeDb || activeUserId !== userId || !clientMsgId) return;
    try {
      await activeDb.runAsync('DELETE FROM outbox_messages WHERE client_msg_id = ?', [clientMsgId]);
    } catch {
      // ignore outbox delete failures
    }
  });
}

export function saveDraftToDB(userId: string, draft: ChatDraft): Promise<void> {
  return enqueue(async () => {
    if (!activeDb || activeUserId !== userId || !draft.assistant_id) return;
    try {
      await activeDb.runAsync(
        `INSERT OR REPLACE INTO drafts
          (assistant_id, text, attachments_json, reply_to_seq, updated_at)
         VALUES (?, ?, ?, ?, ?)`,
        [
          draft.assistant_id,
          draft.text,
          JSON.stringify(draft.attachments ?? []),
          draft.reply_to_seq ?? null,
          draft.updated_at,
        ],
      );
    } catch {
      // ignore draft write failures
    }
  });
}

export function deleteDraftFromDB(userId: string, assistantId: string): Promise<void> {
  return enqueue(async () => {
    if (!activeDb || activeUserId !== userId || !assistantId) return;
    try {
      await activeDb.runAsync('DELETE FROM drafts WHERE assistant_id = ?', [assistantId]);
    } catch {
      // ignore draft delete failures
    }
  });
}

export function searchMessagesInDB(
  userId: string,
  rawQuery: string,
  options?: { assistantId?: string; limit?: number },
): Promise<MessageSearchHit[]> {
  return enqueue(async () => {
    const trimmed = rawQuery.trim();
    if (!trimmed || !activeDb || activeUserId !== userId) return [];
    const db = activeDb;
    const limit = Math.max(1, Math.min(options?.limit ?? 50, 100));
    const assistantId = options?.assistantId;
    const ftsQuery = fts5Available ? buildFts5Query(trimmed) : null;

    try {
      let rows: { assistant_id: string; seq: number; payload_json: string }[] = [];
      if (ftsQuery) {
        try {
          rows = assistantId
            ? await db.getAllAsync<{ assistant_id: string; seq: number; payload_json: string }>(
                `SELECT m.assistant_id, m.seq, m.payload_json
                 FROM messages_fts f
                 JOIN messages m ON m.assistant_id = f.assistant_id AND m.seq = f.seq
                 WHERE f.content_text MATCH ? AND m.assistant_id = ?
                 ORDER BY m.created_at DESC, m.seq DESC
                 LIMIT ?`,
                [ftsQuery, assistantId, limit],
              )
            : await db.getAllAsync<{ assistant_id: string; seq: number; payload_json: string }>(
                `SELECT m.assistant_id, m.seq, m.payload_json
                 FROM messages_fts f
                 JOIN messages m ON m.assistant_id = f.assistant_id AND m.seq = f.seq
                 WHERE f.content_text MATCH ?
                 ORDER BY m.created_at DESC, m.seq DESC
                 LIMIT ?`,
                [ftsQuery, limit],
              );
        } catch {
          rows = [];
        }
      }

      if (rows.length === 0) {
        const likePattern = `%${escapeSqlLikePattern(trimmed)}%`;
        rows = assistantId
          ? await db.getAllAsync<{ assistant_id: string; seq: number; payload_json: string }>(
              `SELECT assistant_id, seq, payload_json
               FROM messages
               WHERE assistant_id = ? AND content_text LIKE ? ESCAPE '\\'
               ORDER BY created_at DESC, seq DESC
               LIMIT ?`,
              [assistantId, likePattern, limit],
            )
          : await db.getAllAsync<{ assistant_id: string; seq: number; payload_json: string }>(
              `SELECT assistant_id, seq, payload_json
               FROM messages
               WHERE content_text LIKE ? ESCAPE '\\'
               ORDER BY created_at DESC, seq DESC
               LIMIT ?`,
              [likePattern, limit],
            );
      }

      const hits: MessageSearchHit[] = [];
      for (const row of rows) {
        try {
          const msg = JSON.parse(row.payload_json) as Message;
          if (!msg || !msg.id || msg.seq <= 0) continue;
          hits.push({
            assistant_id: row.assistant_id,
            seq: row.seq,
            message: msg,
            snippet: extractSearchSnippet(msg.content_text || '', trimmed),
          });
        } catch {
          // skip corrupt row
        }
      }
      return hits;
    } catch {
      return [];
    }
  });
}

export function loadMessagesFromSeqInDB(
  userId: string,
  assistantId: string,
  minSeq: number,
  maxRows = 240,
): Promise<Message[]> {
  return enqueue(async () => {
    if (!activeDb || activeUserId !== userId || !assistantId || minSeq <= 0) return [];
    const db = activeDb;
    try {
      const rows = await db.getAllAsync<{ payload_json: string }>(
        'SELECT payload_json FROM messages WHERE assistant_id = ? AND seq >= ? ORDER BY seq ASC LIMIT ?',
        [assistantId, Math.max(1, minSeq), maxRows],
      );
      const result: Message[] = [];
      for (const row of rows) {
        try {
          const msg = JSON.parse(row.payload_json) as Message;
          if (msg && msg.id && msg.seq > 0) {
            result.push(msg);
          }
        } catch {
          // skip corrupt row
        }
      }
      return result;
    } catch {
      return [];
    }
  });
}
