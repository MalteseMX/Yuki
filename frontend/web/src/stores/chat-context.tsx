import {
  ApiError,
  chatSyncCursor,
  extractSearchSnippet,
  isRetryableSendError,
  mergeMessages,
  normalizeApprovalEvent,
  outboxRecordToOptimisticMessage,
  selectAutoRetryCandidates,
  sortAssistants,
  syncChatDeltaPages,
  YukiWsClient,
  type Assistant,
  type AssistantStatus,
  type ChatDraft,
  type DraftAttachment,
  type Message,
  type MessagePart,
  type MessageSearchHit,
  type OutboxRecord,
  type ToolApproval,
  type WSEnvelope,
  type WsConnectionState,
} from '@yuki/core';
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { toast } from 'sonner';
import { httpClient, yukiApi } from '@/adapters/api.ts';
import {
  closeUserChatDB,
  DEFAULT_LOCAL_PAGE_SIZE,
  deleteAssistantFromDB,
  deleteDraftFromDB,
  deleteOutboxMessageFromDB,
  hydrateChatDB,
  loadMessagesFromSeqInDB,
  loadMessagesPageFromDB,
  saveAssistantsToDB,
  saveDraftToDB,
  saveOutboxMessageToDB,
  searchMessagesInDB,
  upsertMessagesToDB,
} from '@/adapters/chat-db.ts';
import { useAuth } from '@/stores/auth-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export interface ActiveRunMeta {
  runId: string;
  toolName?: string | null;
  cancelling?: boolean;
}

export interface ChatAssistantsValue {
  assistants: Assistant[];
  bootstrapping: boolean;
  wsState: WsConnectionState;
  totalUnread: number;
}

export interface ChatTimelineValue {
  messagesByAssistant: Record<string, Message[]>;
  activeRuns: Record<string, ActiveRunMeta>;
  approvalsByAssistant: Record<string, ToolApproval[]>;
}

export interface ChatDraftsValue {
  draftsByAssistant: Record<string, ChatDraft>;
}

export interface ChatActionsValue {
  refreshBootstrap: () => Promise<void>;
  loadMessages: (assistantId: string, beforeSeq?: number) => Promise<Message[]>;
  loadPendingApprovals: (assistantId: string) => Promise<ToolApproval[]>;
  decideApproval: (
    assistantId: string,
    approvalId: string,
    decision: 'approved' | 'rejected',
    note?: string,
  ) => Promise<ToolApproval>;
  searchMessages: (
    query: string,
    assistantId?: string,
    limit?: number,
  ) => Promise<MessageSearchHit[]>;
  ensureMessageSeqLoaded: (assistantId: string, targetSeq: number) => Promise<boolean>;
  setAssistantDraft: (
    assistantId: string,
    draft: { text: string; attachments: DraftAttachment[]; replyToSeq?: number | null },
  ) => void;
  clearAssistantDraft: (assistantId: string) => void;
  sendMessage: (
    assistantId: string,
    text: string,
    parts?: MessagePart[],
    replyToSeq?: number,
  ) => Promise<Message>;
  retryMessage: (assistantId: string, optimisticId: string) => Promise<void>;
  discardFailedMessage: (assistantId: string, optimisticId: string) => void;
  markRead: (assistantId: string, seq: number) => void;
  cancelActiveRun: (assistantId: string) => Promise<void>;
  upsertAssistantLocal: (assistant: Assistant) => void;
  removeAssistantLocal: (assistantId: string) => void;
  setActiveChatId: (assistantId: string | null) => void;
}

export type ChatContextValue = ChatAssistantsValue &
  ChatTimelineValue &
  ChatDraftsValue &
  ChatActionsValue;

const ChatAssistantsContext = createContext<ChatAssistantsValue | null>(null);
const ChatTimelineContext = createContext<ChatTimelineValue | null>(null);
const ChatDraftsContext = createContext<ChatDraftsValue | null>(null);
const ChatActionsContext = createContext<ChatActionsValue | null>(null);

function makeClientMsgId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `web-${crypto.randomUUID()}`;
  }
  return `web-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

export function ChatProvider({ children }: { children: ReactNode }) {
  const { user } = useAuth();
  const { t } = useAppTranslation();

  const [assistants, setAssistants] = useState<Assistant[]>([]);
  const [bootstrapping, setBootstrapping] = useState(false);
  const [wsState, setWsState] = useState<WsConnectionState>('disconnected');
  const [messagesByAssistant, setMessagesByAssistant] = useState<Record<string, Message[]>>({});
  const [draftsByAssistant, setDraftsByAssistant] = useState<Record<string, ChatDraft>>({});
  const [activeRuns, setActiveRuns] = useState<Record<string, ActiveRunMeta>>({});
  const [approvalsByAssistant, setApprovalsByAssistant] = useState<Record<string, ToolApproval[]>>(
    {},
  );

  const removedIdsRef = useRef(new Set<string>());
  const wsRef = useRef<YukiWsClient | null>(null);
  const activeChatRef = useRef<string | null>(null);
  const userIdRef = useRef<string | null>(null);
  const assistantsRef = useRef<Assistant[]>([]);
  const messagesRef = useRef<Record<string, Message[]>>({});
  const activeRunsRef = useRef<Record<string, ActiveRunMeta>>({});
  const outboxRef = useRef<OutboxRecord[]>([]);
  const flushingOutboxRef = useRef(false);

  useEffect(() => {
    userIdRef.current = user?.id ?? null;
  }, [user?.id]);

  useEffect(() => {
    assistantsRef.current = assistants;
  }, [assistants]);

  useEffect(() => {
    messagesRef.current = messagesByAssistant;
  }, [messagesByAssistant]);

  useEffect(() => {
    activeRunsRef.current = activeRuns;
  }, [activeRuns]);

  const setActiveChatId = useCallback((assistantId: string | null) => {
    activeChatRef.current = assistantId;
  }, []);

  const persistAssistants = useCallback((list: Assistant[]) => {
    const uid = userIdRef.current;
    if (uid) void saveAssistantsToDB(uid, list);
  }, []);

  const upsertAssistantLocal = useCallback(
    (assistant: Assistant) => {
      removedIdsRef.current.delete(assistant.id);
      setAssistants((prev) => {
        const exists = prev.some((a) => a.id === assistant.id);
        const next = sortAssistants(
          exists
            ? prev.map((a) => (a.id === assistant.id ? { ...a, ...assistant } : a))
            : [...prev, assistant],
        );
        persistAssistants(next);
        return next;
      });
    },
    [persistAssistants],
  );

  const removeAssistantLocal = useCallback((assistantId: string) => {
    removedIdsRef.current.add(assistantId);
    setAssistants((prev) => prev.filter((a) => a.id !== assistantId));
    setMessagesByAssistant((prev) => {
      const next = { ...prev };
      delete next[assistantId];
      return next;
    });
    setDraftsByAssistant((prev) => {
      const next = { ...prev };
      delete next[assistantId];
      return next;
    });
    outboxRef.current = outboxRef.current.filter((r) => r.assistantId !== assistantId);
    const uid = userIdRef.current;
    if (uid) void deleteAssistantFromDB(uid, assistantId);
  }, []);

  const markRead = useCallback((assistantId: string, seq: number) => {
    if (!assistantId || seq <= 0) return;
    setAssistants((prev) =>
      prev.map((a) =>
        a.id === assistantId
          ? { ...a, lastReadSeq: Math.max(a.lastReadSeq, seq), unreadCount: 0 }
          : a,
      ),
    );
    wsRef.current?.sendAckRead(assistantId, seq);
    void yukiApi.markRead(assistantId, seq).catch(() => undefined);
  }, []);

  const applyIncomingMessage = useCallback(
    (assistantId: string, msg: Message) => {
      if (removedIdsRef.current.has(assistantId)) return;
      setMessagesByAssistant((prev) => {
        const merged = mergeMessages(prev[assistantId] ?? [], [msg]);
        return { ...prev, [assistantId]: merged };
      });
      const uid = userIdRef.current;
      if (uid && !msg._optimistic && msg.seq > 0) {
        void upsertMessagesToDB(uid, [msg]);
      }

      const isActive = activeChatRef.current === assistantId;
      setAssistants((prev) => {
        const next = sortAssistants(
          prev.map((a) => {
            if (a.id !== assistantId) return a;
            const nextLastSeq = Math.max(a.lastSeq, msg.seq || 0);
            const shouldInc = msg.role !== 'user' && !isActive && msg.seq > a.lastSeq;
            return {
              ...a,
              lastSeq: nextLastSeq,
              lastMessage: msg,
              lastMessageAt: msg.createdAt,
              unreadCount: isActive ? 0 : shouldInc ? a.unreadCount + 1 : a.unreadCount,
              lastReadSeq: isActive ? Math.max(a.lastReadSeq, nextLastSeq) : a.lastReadSeq,
            };
          }),
        );
        persistAssistants(next);
        return next;
      });

      if (isActive && msg.seq > 0 && msg.role !== 'user') {
        wsRef.current?.sendAckRead(assistantId, msg.seq);
        void yukiApi.markRead(assistantId, msg.seq).catch(() => undefined);
      }
    },
    [persistAssistants],
  );

  const loadPendingApprovals = useCallback(async (assistantId: string) => {
    try {
      const res = await yukiApi.listPendingApprovals(assistantId);
      const items = (res.items ?? []).filter((a) => a.status === 'pending');
      setApprovalsByAssistant((prev) => ({ ...prev, [assistantId]: items }));
      return items;
    } catch {
      return [];
    }
  }, []);

  const decideApproval = useCallback(
    async (
      assistantId: string,
      approvalId: string,
      decision: 'approved' | 'rejected',
      note?: string,
    ) => {
      const updated = await yukiApi.decideApproval(approvalId, decision, note);
      setApprovalsByAssistant((prev) => ({
        ...prev,
        [assistantId]: (prev[assistantId] ?? []).filter((a) => a.id !== approvalId),
      }));
      return updated;
    },
    [],
  );

  const runDeltaSync = useCallback(
    async (targetAssistants?: Assistant[]) => {
      const uid = userIdRef.current;
      if (!uid) return;
      const list = targetAssistants ?? assistantsRef.current;
      if (list.length === 0) return;

      const cursors: Record<string, number> = {};
      for (const a of list) {
        const localMsgs = messagesRef.current[a.id] ?? [];
        cursors[a.id] = chatSyncCursor(localMsgs, a.lastSeq);
      }

      try {
        await syncChatDeltaPages(
          cursors,
          (c) => yukiApi.syncDelta(c),
          (deltas) => {
            for (const delta of deltas) {
              const aid = delta.assistantId;
              if (removedIdsRef.current.has(aid)) continue;
              if (delta.messages?.length) {
                setMessagesByAssistant((prev) => ({
                  ...prev,
                  [aid]: mergeMessages(prev[aid] ?? [], delta.messages),
                }));
                void upsertMessagesToDB(uid, delta.messages);
              }
              setAssistants((prev) => {
                const next = sortAssistants(
                  prev.map((a) =>
                    a.id === aid
                      ? {
                          ...a,
                          lastSeq: Math.max(a.lastSeq, delta.lastSeq),
                          lastReadSeq: Math.max(a.lastReadSeq, delta.lastReadSeq),
                          unreadCount: activeChatRef.current === aid ? 0 : delta.unreadCount,
                          lastMessage: delta.messages?.at(-1) ?? a.lastMessage,
                          lastMessageAt: delta.messages?.at(-1)?.createdAt ?? a.lastMessageAt,
                        }
                      : a,
                  ),
                );
                persistAssistants(next);
                return next;
              });
            }
          },
          () => userIdRef.current === uid,
        );
      } catch {
        // ignore transient delta failures
      }
    },
    [persistAssistants],
  );

  const flushOutbox = useCallback(async () => {
    const uid = userIdRef.current;
    if (!uid || flushingOutboxRef.current) return;
    const candidates = selectAutoRetryCandidates(outboxRef.current);
    if (candidates.length === 0) return;
    flushingOutboxRef.current = true;
    try {
      for (const rec of candidates) {
        if (userIdRef.current !== uid) break;
        try {
          const sent = await yukiApi.sendMessage(rec.assistantId, {
            clientMsgId: rec.clientMsgId,
            contentText: rec.contentText,
            parts: rec.parts,
            replyToSeq: rec.replyToSeq ?? undefined,
          });
          outboxRef.current = outboxRef.current.filter((r) => r.clientMsgId !== rec.clientMsgId);
          void deleteOutboxMessageFromDB(uid, rec.clientMsgId);
          applyIncomingMessage(rec.assistantId, sent);
        } catch (err) {
          const retryable = isRetryableSendError(err);
          const updated: OutboxRecord = {
            ...rec,
            status: 'failed',
            retryable,
            errorText: err instanceof ApiError ? err.message : undefined,
          };
          outboxRef.current = outboxRef.current.map((r) =>
            r.clientMsgId === rec.clientMsgId ? updated : r,
          );
          void saveOutboxMessageToDB(uid, updated);
          setMessagesByAssistant((prev) => ({
            ...prev,
            [rec.assistantId]: (prev[rec.assistantId] ?? []).map((m) =>
              m.clientMsgId === rec.clientMsgId ? { ...m, _failed: true } : m,
            ),
          }));
          if (retryable) break;
        }
      }
    } finally {
      flushingOutboxRef.current = false;
    }
  }, [applyIncomingMessage]);

  const refreshBootstrap = useCallback(async () => {
    const uid = userIdRef.current;
    if (!uid) return;
    setBootstrapping(true);
    try {
      const payload = await yukiApi.syncBootstrap();
      if (userIdRef.current !== uid) return;
      const filtered = (payload.assistants ?? []).filter((a) => !removedIdsRef.current.has(a.id));
      const sorted = sortAssistants(filtered);
      setAssistants(sorted);
      persistAssistants(sorted);
      void runDeltaSync(sorted);
    } catch {
      // keep cached assistants
    } finally {
      if (userIdRef.current === uid) setBootstrapping(false);
    }
  }, [persistAssistants, runDeltaSync]);

  const handleWsEvent = useCallback(
    (env: WSEnvelope) => {
      const data = env.data ?? {};
      const assistantId =
        env.assistantId || (typeof data.assistantId === 'string' ? data.assistantId : '');

      switch (env.type) {
        case 'message.created':
        case 'message.updated': {
          const msg = (data.message ?? data) as Message;
          const aid = msg.assistantId || assistantId;
          if (aid && msg.id) {
            applyIncomingMessage(aid, msg);
          }
          break;
        }
        case 'assistant.status': {
          const status = data.status as AssistantStatus | undefined;
          const runId = typeof data.runId === 'string' ? data.runId : '';
          const toolName = typeof data.toolName === 'string' ? data.toolName : null;
          if (assistantId && status) {
            setAssistants((prev) =>
              prev.map((a) => (a.id === assistantId ? { ...a, status } : a)),
            );
            if (status === 'idle') {
              setActiveRuns((prev) => {
                if (!prev[assistantId]) return prev;
                const next = { ...prev };
                delete next[assistantId];
                return next;
              });
            } else {
              setActiveRuns((prev) => ({
                ...prev,
                [assistantId]: {
                  runId: runId || prev[assistantId]?.runId || '',
                  toolName,
                },
              }));
            }
          }
          break;
        }
        case 'run.started': {
          const runId = typeof data.runId === 'string' ? data.runId : '';
          if (assistantId && runId) {
            setActiveRuns((prev) => ({ ...prev, [assistantId]: { runId } }));
            setAssistants((prev) =>
              prev.map((a) => (a.id === assistantId ? { ...a, status: 'typing' } : a)),
            );
          }
          break;
        }
        case 'run.completed':
        case 'run.failed':
        case 'run.cancelled': {
          if (assistantId) {
            setActiveRuns((prev) => {
              const next = { ...prev };
              delete next[assistantId];
              return next;
            });
            setAssistants((prev) =>
              prev.map((a) => (a.id === assistantId ? { ...a, status: 'idle' } : a)),
            );
          }
          break;
        }
        case 'approval.requested': {
          const approval = normalizeApprovalEvent(data, assistantId);
          if (approval) {
            const aid = approval.assistantId;
            setApprovalsByAssistant((prev) => {
              const list = prev[aid] ?? [];
              const next = list.some((x) => x.id === approval.id)
                ? list.map((x) => (x.id === approval.id ? approval : x))
                : [approval, ...list];
              return { ...prev, [aid]: next };
            });
          }
          break;
        }
        case 'approval.resolved': {
          const resolved = normalizeApprovalEvent(data, assistantId);
          const approvalId =
            resolved?.id ||
            (typeof data.approvalId === 'string'
              ? data.approvalId
              : typeof data.id === 'string'
                ? data.id
                : '');
          const aid = resolved?.assistantId || assistantId;
          if (aid && approvalId) {
            setApprovalsByAssistant((prev) => ({
              ...prev,
              [aid]: (prev[aid] ?? []).filter((x) => x.id !== approvalId),
            }));
          }
          break;
        }
        case 'assistant.updated': {
          const updated = (data.assistant ?? data) as Assistant;
          if (updated?.id) upsertAssistantLocal(updated);
          break;
        }
        case 'assistant.deleted': {
          if (assistantId) removeAssistantLocal(assistantId);
          break;
        }
        case 'unread.updated': {
          const unreadCount = typeof data.unreadCount === 'number' ? data.unreadCount : undefined;
          const lastReadSeq = typeof data.lastReadSeq === 'number' ? data.lastReadSeq : undefined;
          if (assistantId && unreadCount !== undefined) {
            setAssistants((prev) =>
              prev.map((a) =>
                a.id === assistantId
                  ? {
                      ...a,
                      unreadCount: activeChatRef.current === assistantId ? 0 : unreadCount,
                      lastReadSeq: lastReadSeq ?? a.lastReadSeq,
                    }
                  : a,
              ),
            );
          }
          break;
        }
        default:
          break;
      }
    },
    [applyIncomingMessage, removeAssistantLocal, upsertAssistantLocal],
  );

  // Hydrate DB + bootstrap + start WS when user signs in
  useEffect(() => {
    if (!user?.id) {
      wsRef.current?.stop();
      wsRef.current = null;
      closeUserChatDB();
      outboxRef.current = [];
      removedIdsRef.current.clear();
      queueMicrotask(() => {
        setAssistants([]);
        setMessagesByAssistant({});
        setDraftsByAssistant({});
        setActiveRuns({});
        setApprovalsByAssistant({});
      });
      return;
    }

    const uid = user.id;
    let active = true;

    void hydrateChatDB(uid).then((hydrated) => {
      if (!active || userIdRef.current !== uid) return;
      if (hydrated.assistants.length > 0) {
        setAssistants(sortAssistants(hydrated.assistants));
      }
      const nextMsgs: Record<string, Message[]> = { ...hydrated.messagesByAssistant };
      outboxRef.current = hydrated.outbox;
      for (const rec of hydrated.outbox) {
        const opt = outboxRecordToOptimisticMessage(rec, uid);
        nextMsgs[rec.assistantId] = mergeMessages(nextMsgs[rec.assistantId] ?? [], [opt]);
      }
      setMessagesByAssistant(nextMsgs);
      setDraftsByAssistant(hydrated.draftsByAssistant);
      void refreshBootstrap();
    });

    const client = new YukiWsClient({
      getWsBaseUrl: () => httpClient.getWsBaseUrl(),
      issueWsTicket: () => yukiApi.issueWsTicket(),
      onEvent: handleWsEvent,
      onStateChange: setWsState,
      onConnected: (reconnected) => {
        if (reconnected) {
          void runDeltaSync();
        }
        void flushOutbox();
      },
    });
    wsRef.current = client;
    client.start();

    const onFocusOrVisible = () => {
      if (typeof document === 'undefined' || document.visibilityState === 'visible') {
        client.ensureAlive();
        void flushOutbox();
      }
    };
    const onOnline = () => {
      client.ensureAlive();
      void flushOutbox();
    };
    window.addEventListener('online', onOnline);
    document.addEventListener('visibilitychange', onFocusOrVisible);

    return () => {
      active = false;
      window.removeEventListener('online', onOnline);
      document.removeEventListener('visibilitychange', onFocusOrVisible);
      client.stop();
      if (wsRef.current === client) wsRef.current = null;
    };
  }, [user?.id, flushOutbox, handleWsEvent, refreshBootstrap, runDeltaSync]);

  const loadMessages = useCallback(async (assistantId: string, beforeSeq?: number) => {
    const uid = userIdRef.current;
    if (uid && beforeSeq === undefined) {
      const cached = await loadMessagesPageFromDB(uid, assistantId, undefined, DEFAULT_LOCAL_PAGE_SIZE);
      if (cached.length > 0) {
        setMessagesByAssistant((prev) => ({
          ...prev,
          [assistantId]: mergeMessages(prev[assistantId] ?? [], cached),
        }));
      }
    }

    try {
      const res = await yukiApi.listMessages(assistantId, {
        beforeSeq,
        limit: DEFAULT_LOCAL_PAGE_SIZE,
      });
      const items = res.items ?? [];
      if (items.length > 0) {
        setMessagesByAssistant((prev) => ({
          ...prev,
          [assistantId]: mergeMessages(prev[assistantId] ?? [], items),
        }));
        if (uid) void upsertMessagesToDB(uid, items);
      }
      return items;
    } catch {
      return [];
    }
  }, []);

  const searchMessages = useCallback(
    async (query: string, assistantId?: string, limit = 40): Promise<MessageSearchHit[]> => {
      const uid = userIdRef.current;
      const trimmed = query.trim();
      if (!trimmed) return [];
      if (uid) {
        const dbHits = await searchMessagesInDB(uid, trimmed, assistantId, limit);
        if (dbHits.length > 0) return dbHits;
      }
      const lower = trimmed.toLowerCase();
      const hits: MessageSearchHit[] = [];
      const entries = assistantId
        ? [[assistantId, messagesRef.current[assistantId] ?? []] as const]
        : Object.entries(messagesRef.current);
      for (const [aid, list] of entries) {
        for (let i = list.length - 1; i >= 0; i -= 1) {
          const msg = list[i];
          if (!msg.contentText?.toLowerCase().includes(lower)) continue;
          hits.push({
            assistantId: aid,
            seq: msg.seq,
            message: msg,
            snippet: extractSearchSnippet(msg.contentText, trimmed),
          });
          if (hits.length >= limit) return hits;
        }
      }
      return hits;
    },
    [],
  );

  const ensureMessageSeqLoaded = useCallback(
    async (assistantId: string, targetSeq: number): Promise<boolean> => {
      const current = messagesRef.current[assistantId] ?? [];
      if (current.some((m) => m.seq === targetSeq)) return true;
      const uid = userIdRef.current;
      if (uid) {
        const fromDb = await loadMessagesFromSeqInDB(uid, assistantId, Math.max(1, targetSeq - 15));
        if (fromDb.some((m) => m.seq === targetSeq)) {
          setMessagesByAssistant((prev) => ({
            ...prev,
            [assistantId]: mergeMessages(prev[assistantId] ?? [], fromDb),
          }));
          return true;
        }
      }
      try {
        const res = await yukiApi.listMessages(assistantId, {
          afterSeq: Math.max(0, targetSeq - 15),
          limit: 60,
        });
        const items = res.items ?? [];
        if (items.length > 0) {
          setMessagesByAssistant((prev) => ({
            ...prev,
            [assistantId]: mergeMessages(prev[assistantId] ?? [], items),
          }));
          if (uid) void upsertMessagesToDB(uid, items);
          return items.some((m) => m.seq === targetSeq);
        }
      } catch {
        // ignore
      }
      return false;
    },
    [],
  );

  const setAssistantDraft = useCallback(
    (
      assistantId: string,
      draft: { text: string; attachments: DraftAttachment[]; replyToSeq?: number | null },
    ) => {
      const uid = userIdRef.current;
      const isEmpty = !draft.text.trim() && draft.attachments.length === 0 && !draft.replyToSeq;
      if (isEmpty) {
        setDraftsByAssistant((prev) => {
          if (!prev[assistantId]) return prev;
          const next = { ...prev };
          delete next[assistantId];
          return next;
        });
        if (uid) void deleteDraftFromDB(uid, assistantId);
        return;
      }
      const record: ChatDraft = {
        text: draft.text,
        attachments: draft.attachments,
        replyToSeq: draft.replyToSeq ?? null,
        updatedAt: new Date().toISOString(),
      };
      setDraftsByAssistant((prev) => ({ ...prev, [assistantId]: record }));
      if (uid) void saveDraftToDB(uid, assistantId, record);
    },
    [],
  );

  const clearAssistantDraft = useCallback((assistantId: string) => {
    setDraftsByAssistant((prev) => {
      if (!prev[assistantId]) return prev;
      const next = { ...prev };
      delete next[assistantId];
      return next;
    });
    const uid = userIdRef.current;
    if (uid) void deleteDraftFromDB(uid, assistantId);
  }, []);

  const sendMessage = useCallback(
    async (
      assistantId: string,
      text: string,
      parts?: MessagePart[],
      replyToSeq?: number,
    ): Promise<Message> => {
      const uid = userIdRef.current ?? 'me';
      const clientMsgId = makeClientMsgId();
      const nowIso = new Date().toISOString();
      const finalParts: MessagePart[] =
        parts && parts.length > 0 ? parts : [{ type: 'text', text }];

      const outboxRec: OutboxRecord = {
        clientMsgId,
        assistantId,
        contentText: text,
        parts: finalParts,
        replyToSeq: replyToSeq ?? null,
        status: 'pending',
        retryable: true,
        createdAt: nowIso,
      };
      outboxRef.current = [...outboxRef.current, outboxRec];
      void saveOutboxMessageToDB(uid, outboxRec);

      const optimistic = outboxRecordToOptimisticMessage(outboxRec, uid);
      applyIncomingMessage(assistantId, optimistic);

      try {
        const sent = await yukiApi.sendMessage(assistantId, {
          clientMsgId,
          contentText: text,
          parts: finalParts,
          replyToSeq,
        });
        outboxRef.current = outboxRef.current.filter((r) => r.clientMsgId !== clientMsgId);
        void deleteOutboxMessageFromDB(uid, clientMsgId);
        applyIncomingMessage(assistantId, sent);
        return sent;
      } catch (err) {
        const retryable = isRetryableSendError(err);
        const failedRec: OutboxRecord = {
          ...outboxRec,
          status: 'failed',
          retryable,
          errorText: err instanceof ApiError ? err.message : t('common.actionFailed'),
        };
        outboxRef.current = outboxRef.current.map((r) =>
          r.clientMsgId === clientMsgId ? failedRec : r,
        );
        void saveOutboxMessageToDB(uid, failedRec);
        setMessagesByAssistant((prev) => ({
          ...prev,
          [assistantId]: (prev[assistantId] ?? []).map((m) =>
            m.clientMsgId === clientMsgId ? { ...m, _failed: true } : m,
          ),
        }));
        toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
        throw err;
      }
    },
    [applyIncomingMessage, t],
  );

  const retryMessage = useCallback(
    async (assistantId: string, optimisticId: string) => {
      const uid = userIdRef.current;
      const rec = outboxRef.current.find(
        (r) => r.clientMsgId === optimisticId && r.assistantId === assistantId,
      );
      if (!rec) return;

      setMessagesByAssistant((prev) => ({
        ...prev,
        [assistantId]: (prev[assistantId] ?? []).map((m) =>
          m.clientMsgId === optimisticId ? { ...m, _failed: false } : m,
        ),
      }));

      try {
        const sent = await yukiApi.sendMessage(assistantId, {
          clientMsgId: rec.clientMsgId,
          contentText: rec.contentText,
          parts: rec.parts,
          replyToSeq: rec.replyToSeq ?? undefined,
        });
        outboxRef.current = outboxRef.current.filter((r) => r.clientMsgId !== rec.clientMsgId);
        if (uid) void deleteOutboxMessageFromDB(uid, rec.clientMsgId);
        applyIncomingMessage(assistantId, sent);
      } catch (err) {
        setMessagesByAssistant((prev) => ({
          ...prev,
          [assistantId]: (prev[assistantId] ?? []).map((m) =>
            m.clientMsgId === optimisticId ? { ...m, _failed: true } : m,
          ),
        }));
        toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
      }
    },
    [applyIncomingMessage, t],
  );

  const discardFailedMessage = useCallback((assistantId: string, optimisticId: string) => {
    outboxRef.current = outboxRef.current.filter((r) => r.clientMsgId !== optimisticId);
    const uid = userIdRef.current;
    if (uid) void deleteOutboxMessageFromDB(uid, optimisticId);
    setMessagesByAssistant((prev) => ({
      ...prev,
      [assistantId]: (prev[assistantId] ?? []).filter(
        (m) => m.id !== optimisticId && m.clientMsgId !== optimisticId,
      ),
    }));
  }, []);

  const cancelActiveRun = useCallback(
    async (assistantId: string) => {
      const run = activeRunsRef.current[assistantId];
      if (!run?.runId || run.cancelling) return;
      setActiveRuns((prev) => ({
        ...prev,
        [assistantId]: { ...run, cancelling: true },
      }));
      try {
        await yukiApi.cancelRun(run.runId);
      } catch (err) {
        toast.error(err instanceof ApiError ? err.message : t('common.actionFailed'));
      } finally {
        setActiveRuns((prev) => {
          const next = { ...prev };
          delete next[assistantId];
          return next;
        });
        setAssistants((prev) =>
          prev.map((a) => (a.id === assistantId ? { ...a, status: 'idle' } : a)),
        );
      }
    },
    [t],
  );

  const totalUnread = useMemo(
    () =>
      assistants.reduce((sum, a) => (a.archived ? sum : sum + Math.max(0, a.unreadCount || 0)), 0),
    [assistants],
  );

  const assistantsValue = useMemo<ChatAssistantsValue>(
    () => ({ assistants, bootstrapping, wsState, totalUnread }),
    [assistants, bootstrapping, wsState, totalUnread],
  );

  const timelineValue = useMemo<ChatTimelineValue>(
    () => ({ messagesByAssistant, activeRuns, approvalsByAssistant }),
    [messagesByAssistant, activeRuns, approvalsByAssistant],
  );

  const draftsValue = useMemo<ChatDraftsValue>(
    () => ({ draftsByAssistant }),
    [draftsByAssistant],
  );

  const actionsValue = useMemo<ChatActionsValue>(
    () => ({
      refreshBootstrap,
      loadMessages,
      loadPendingApprovals,
      decideApproval,
      searchMessages,
      ensureMessageSeqLoaded,
      setAssistantDraft,
      clearAssistantDraft,
      sendMessage,
      retryMessage,
      discardFailedMessage,
      markRead,
      cancelActiveRun,
      upsertAssistantLocal,
      removeAssistantLocal,
      setActiveChatId,
    }),
    [
      refreshBootstrap,
      loadMessages,
      loadPendingApprovals,
      decideApproval,
      searchMessages,
      ensureMessageSeqLoaded,
      setAssistantDraft,
      clearAssistantDraft,
      sendMessage,
      retryMessage,
      discardFailedMessage,
      markRead,
      cancelActiveRun,
      upsertAssistantLocal,
      removeAssistantLocal,
      setActiveChatId,
    ],
  );

  return (
    <ChatActionsContext.Provider value={actionsValue}>
      <ChatAssistantsContext.Provider value={assistantsValue}>
        <ChatTimelineContext.Provider value={timelineValue}>
          <ChatDraftsContext.Provider value={draftsValue}>{children}</ChatDraftsContext.Provider>
        </ChatTimelineContext.Provider>
      </ChatAssistantsContext.Provider>
    </ChatActionsContext.Provider>
  );
}

// oxlint-disable-next-line react/only-export-components
export function useChatAssistants(): ChatAssistantsValue {
  const ctx = useContext(ChatAssistantsContext);
  if (!ctx) throw new Error('useChatAssistants must be used inside ChatProvider');
  return ctx;
}

// oxlint-disable-next-line react/only-export-components
export function useChatTimeline(): ChatTimelineValue {
  const ctx = useContext(ChatTimelineContext);
  if (!ctx) throw new Error('useChatTimeline must be used inside ChatProvider');
  return ctx;
}

// oxlint-disable-next-line react/only-export-components
export function useChatDrafts(): ChatDraftsValue {
  const ctx = useContext(ChatDraftsContext);
  if (!ctx) throw new Error('useChatDrafts must be used inside ChatProvider');
  return ctx;
}

// oxlint-disable-next-line react/only-export-components
export function useChatActions(): ChatActionsValue {
  const ctx = useContext(ChatActionsContext);
  if (!ctx) throw new Error('useChatActions must be used inside ChatProvider');
  return ctx;
}

// oxlint-disable-next-line react/only-export-components
export function useChat(): ChatContextValue {
  const assistants = useChatAssistants();
  const timeline = useChatTimeline();
  const drafts = useChatDrafts();
  const actions = useChatActions();
  return useMemo(
    () => ({ ...assistants, ...timeline, ...drafts, ...actions }),
    [assistants, timeline, drafts, actions],
  );
}
