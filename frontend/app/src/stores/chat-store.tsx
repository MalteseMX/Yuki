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
import { AppState } from 'react-native';
import { ApiError } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import { showAppToast } from '@/components/glass/toast-host';
import { translate as t } from '@/lib/i18n';
import { chatSyncCursor, syncChatDeltaPages } from '@/lib/chat-delta-sync';
import {
  isRetryableSendError,
  outboxRecordToOptimisticMessage,
  selectAutoRetryCandidates,
  type OutboxRecord,
} from '@/lib/chat-outbox';
import {
  resetPushTokenSyncState,
  setActiveNotificationChatId,
} from '@/lib/notifications';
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
  updateOutboxStatusInDB,
  upsertMessagesToDB,
  type ChatDraft,
  type DraftAttachment,
  type MessageSearchHit,
} from '@/lib/storage/chat-db';
import { extractSearchSnippet } from '@/lib/chat-search';
import type {
  Assistant,
  AssistantStatus,
  Message,
  MessagePart,
  WSEnvelope,
} from '@/lib/types/api';
import { YukiWsClient, type WsConnectionState } from '@/lib/ws/client';
import { useAuth } from '@/stores/auth-store';

export interface ActiveRunMeta {
  runId: string;
  toolName?: string | null;
}

interface ChatContextValue {
  assistants: Assistant[];
  bootstrapping: boolean;
  wsState: WsConnectionState;
  totalUnread: number;
  messagesByAssistant: Record<string, Message[]>;
  draftsByAssistant: Record<string, ChatDraft>;
  activeRuns: Record<string, ActiveRunMeta>;
  refreshBootstrap: () => Promise<void>;
  loadMessages: (assistantId: string, beforeSeq?: number) => Promise<Message[]>;
  searchMessages: (query: string, assistantId?: string, limit?: number) => Promise<MessageSearchHit[]>;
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

const ChatContext = createContext<ChatContextValue | null>(null);

function mergeMessages(existing: Message[], incoming: Message[]): Message[] {
  const byKey = new Map<string, Message>();
  for (const msg of existing) {
    const key = msg.client_msg_id ? `cid:${msg.client_msg_id}` : `id:${msg.id}`;
    byKey.set(key, msg);
  }
  for (const msg of incoming) {
    const key = msg.client_msg_id ? `cid:${msg.client_msg_id}` : `id:${msg.id}`;
    byKey.set(key, msg);
  }
  return Array.from(byKey.values()).sort((a, b) => {
    const aConfirmed = !a._optimistic && a.seq > 0;
    const bConfirmed = !b._optimistic && b.seq > 0;
    if (aConfirmed && bConfirmed) {
      if (a.seq !== b.seq) return a.seq - b.seq;
      return new Date(a.created_at).getTime() - new Date(b.created_at).getTime();
    }
    if (aConfirmed !== bConfirmed) {
      return aConfirmed ? -1 : 1;
    }
    return new Date(a.created_at).getTime() - new Date(b.created_at).getTime();
  });
}

function sortAssistants(list: Assistant[]): Assistant[] {
  return [...list].sort((a, b) => {
    if (a.pinned !== b.pinned) return a.pinned ? -1 : 1;
    const tA = a.last_message_at ? new Date(a.last_message_at).getTime() : new Date(a.created_at).getTime();
    const tB = b.last_message_at ? new Date(b.last_message_at).getTime() : new Date(b.created_at).getTime();
    return tB - tA;
  });
}

export function ChatProvider({ children }: { children: ReactNode }) {
  const { user, localDbKey } = useAuth();
  const [assistants, setAssistants] = useState<Assistant[]>([]);
  const [bootstrapping, setBootstrapping] = useState(false);
  const [wsState, setWsState] = useState<WsConnectionState>('disconnected');
  const [messagesByAssistant, setMessagesByAssistant] = useState<Record<string, Message[]>>({});
  const [draftsByAssistant, setDraftsByAssistant] = useState<Record<string, ChatDraft>>({});
  const [activeRuns, setActiveRuns] = useState<Record<string, ActiveRunMeta>>({});

  const removedAssistantIds = useRef(new Set<string>());
  const wsRef = useRef<YukiWsClient | null>(null);
  const wsStateRef = useRef<WsConnectionState>('disconnected');
  const activeChatRef = useRef<string | null>(null);
  const userIdRef = useRef<string | null>(null);
  const localDbKeyRef = useRef<string | null>(null);
  const serverBootstrappedRef = useRef(false);
  const assistantsRef = useRef<Assistant[]>([]);
  const messagesRef = useRef<Record<string, Message[]>>({});
  const outboxRef = useRef<OutboxRecord[]>([]);
  const flushingOutboxRef = useRef(false);
  const assistantsSaveTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const msgSaveTimersRef = useRef<Map<string, ReturnType<typeof setTimeout>>>(new Map());
  const draftSaveTimersRef = useRef<Map<string, ReturnType<typeof setTimeout>>>(new Map());

  useEffect(() => {
    userIdRef.current = user?.id ?? null;
  }, [user?.id]);

  useEffect(() => {
    localDbKeyRef.current = localDbKey;
  }, [localDbKey]);

  useEffect(() => {
    assistantsRef.current = assistants;
  }, [assistants]);

  useEffect(() => {
    messagesRef.current = messagesByAssistant;
  }, [messagesByAssistant]);

  const clearPendingPersistTimers = useCallback(() => {
    if (assistantsSaveTimerRef.current) {
      clearTimeout(assistantsSaveTimerRef.current);
      assistantsSaveTimerRef.current = null;
    }
    for (const timer of msgSaveTimersRef.current.values()) {
      clearTimeout(timer);
    }
    msgSaveTimersRef.current.clear();
    for (const timer of draftSaveTimersRef.current.values()) {
      clearTimeout(timer);
    }
    draftSaveTimersRef.current.clear();
  }, []);

  const schedulePersistAssistants = useCallback((nextAssistants: Assistant[]) => {
    const uid = userIdRef.current;
    if (!uid) return;
    if (assistantsSaveTimerRef.current) {
      clearTimeout(assistantsSaveTimerRef.current);
    }
    assistantsSaveTimerRef.current = setTimeout(() => {
      assistantsSaveTimerRef.current = null;
      if (userIdRef.current === uid) {
        void saveAssistantsToDB(uid, nextAssistants);
      }
    }, 350);
  }, []);

  const schedulePersistMessages = useCallback((assistantId: string, nextMessages: Message[]) => {
    const uid = userIdRef.current;
    if (!uid || !assistantId) return;
    const prevTimer = msgSaveTimersRef.current.get(assistantId);
    if (prevTimer) {
      clearTimeout(prevTimer);
    }
    const timer = setTimeout(() => {
      msgSaveTimersRef.current.delete(assistantId);
      if (userIdRef.current === uid && !removedAssistantIds.current.has(assistantId)) {
        void upsertMessagesToDB(uid, assistantId, nextMessages);
      }
    }, 250);
    msgSaveTimersRef.current.set(assistantId, timer);
  }, []);

  const setActiveChatId = useCallback((assistantId: string | null) => {
    activeChatRef.current = assistantId;
    setActiveNotificationChatId(assistantId);
  }, []);

  const clearAssistantDraft = useCallback((assistantId: string) => {
    if (!assistantId) return;
    const prevTimer = draftSaveTimersRef.current.get(assistantId);
    if (prevTimer) {
      clearTimeout(prevTimer);
      draftSaveTimersRef.current.delete(assistantId);
    }
    setDraftsByAssistant((prev) => {
      if (!prev[assistantId]) return prev;
      const next = { ...prev };
      delete next[assistantId];
      return next;
    });
    const uid = userIdRef.current;
    if (uid) {
      void deleteDraftFromDB(uid, assistantId);
    }
  }, []);

  const setAssistantDraft = useCallback(
    (
      assistantId: string,
      input: { text: string; attachments: DraftAttachment[]; replyToSeq?: number | null },
    ) => {
      if (!assistantId) return;
      const hasContent =
        input.text.trim().length > 0 ||
        input.attachments.length > 0 ||
        (input.replyToSeq != null && input.replyToSeq > 0);
      if (!hasContent) {
        clearAssistantDraft(assistantId);
        return;
      }

      const draft: ChatDraft = {
        assistant_id: assistantId,
        text: input.text,
        attachments: input.attachments,
        reply_to_seq: input.replyToSeq ?? null,
        updated_at: new Date().toISOString(),
      };
      setDraftsByAssistant((prev) => ({ ...prev, [assistantId]: draft }));

      const uid = userIdRef.current;
      if (!uid) return;
      const prevTimer = draftSaveTimersRef.current.get(assistantId);
      if (prevTimer) {
        clearTimeout(prevTimer);
      }
      const timer = setTimeout(() => {
        draftSaveTimersRef.current.delete(assistantId);
        if (userIdRef.current === uid && !removedAssistantIds.current.has(assistantId)) {
          void saveDraftToDB(uid, draft);
        }
      }, 250);
      draftSaveTimersRef.current.set(assistantId, timer);
    },
    [clearAssistantDraft],
  );

  const upsertOutboxLocal = useCallback((record: OutboxRecord) => {
    const idx = outboxRef.current.findIndex((r) => r.client_msg_id === record.client_msg_id);
    if (idx >= 0) {
      outboxRef.current = outboxRef.current.map((r, i) => (i === idx ? record : r));
    } else {
      outboxRef.current = [...outboxRef.current, record];
    }
    const uid = userIdRef.current;
    if (uid) {
      void saveOutboxMessageToDB(uid, record);
    }
  }, []);

  const updateOutboxLocal = useCallback(
    (clientMsgId: string, status: 'pending' | 'failed', retryable: boolean, errorText?: string | null) => {
      outboxRef.current = outboxRef.current.map((r) =>
        r.client_msg_id === clientMsgId
          ? { ...r, status, retryable, error_text: errorText ?? null }
          : r,
      );
      const uid = userIdRef.current;
      if (uid) {
        void updateOutboxStatusInDB(uid, clientMsgId, status, retryable, errorText);
      }
    },
    [],
  );

  const removeOutboxLocal = useCallback((clientMsgId: string) => {
    if (!clientMsgId) return;
    const existed = outboxRef.current.some((r) => r.client_msg_id === clientMsgId);
    if (existed) {
      outboxRef.current = outboxRef.current.filter((r) => r.client_msg_id !== clientMsgId);
    }
    const uid = userIdRef.current;
    if (uid) {
      void deleteOutboxMessageFromDB(uid, clientMsgId);
    }
  }, []);

  const flushOutbox = useCallback(async () => {
    if (flushingOutboxRef.current) return;
    const uid = userIdRef.current;
    if (!uid) return;
    const candidates = selectAutoRetryCandidates(outboxRef.current).filter(
      (rec) => !removedAssistantIds.current.has(rec.assistant_id),
    );
    if (candidates.length === 0) return;

    flushingOutboxRef.current = true;
    try {
      for (const rec of candidates) {
        if (userIdRef.current !== uid) break;
        if (removedAssistantIds.current.has(rec.assistant_id)) {
          removeOutboxLocal(rec.client_msg_id);
          continue;
        }
        const alreadyConfirmed = (messagesRef.current[rec.assistant_id] ?? []).some(
          (m) => m.client_msg_id === rec.client_msg_id && !m._optimistic && m.seq > 0,
        );
        if (alreadyConfirmed) {
          removeOutboxLocal(rec.client_msg_id);
          continue;
        }

        updateOutboxLocal(rec.client_msg_id, 'pending', true, null);
        setMessagesByAssistant((prev) => ({
          ...prev,
          [rec.assistant_id]: (prev[rec.assistant_id] ?? []).map((m) =>
            m.client_msg_id === rec.client_msg_id ? { ...m, _failed: false } : m,
          ),
        }));

        try {
          const persisted = await yukiApi.sendMessage(rec.assistant_id, {
            client_msg_id: rec.client_msg_id,
            content_text: rec.content_text,
            parts: rec.parts,
            reply_to_seq: rec.reply_to_seq ?? undefined,
          });
          if (userIdRef.current !== uid) break;
          removeOutboxLocal(rec.client_msg_id);
          setMessagesByAssistant((prev) => {
            const merged = mergeMessages(prev[rec.assistant_id] ?? [], [persisted]);
            schedulePersistMessages(rec.assistant_id, merged);
            return {
              ...prev,
              [rec.assistant_id]: merged,
            };
          });
          setAssistants((prev) => {
            const sorted = sortAssistants(
              prev.map((a) =>
                a.id === rec.assistant_id
                  ? {
                      ...a,
                      last_seq: Math.max(a.last_seq, persisted.seq),
                      last_message: persisted,
                      last_message_at: persisted.created_at,
                    }
                  : a,
              ),
            );
            schedulePersistAssistants(sorted);
            return sorted;
          });
        } catch (err) {
          const retryable = isRetryableSendError(err);
          const errMsg = err instanceof ApiError ? err.message : null;
          updateOutboxLocal(rec.client_msg_id, 'failed', retryable, errMsg);
          setMessagesByAssistant((prev) => ({
            ...prev,
            [rec.assistant_id]: (prev[rec.assistant_id] ?? []).map((m) =>
              m.client_msg_id === rec.client_msg_id ? { ...m, _failed: true } : m,
            ),
          }));
          if (retryable) {
            break;
          }
        }
      }
    } finally {
      flushingOutboxRef.current = false;
    }
  }, [removeOutboxLocal, schedulePersistAssistants, schedulePersistMessages, updateOutboxLocal]);

  const removeAssistantLocal = useCallback(
    (assistantId: string) => {
      removedAssistantIds.current.add(assistantId);
      outboxRef.current = outboxRef.current.filter((r) => r.assistant_id !== assistantId);
      const pendingTimer = msgSaveTimersRef.current.get(assistantId);
      if (pendingTimer) {
        clearTimeout(pendingTimer);
        msgSaveTimersRef.current.delete(assistantId);
      }
      if (userIdRef.current) {
        void deleteAssistantFromDB(userIdRef.current, assistantId);
      }
      setAssistants((prev) => {
        const filtered = prev.filter((a) => a.id !== assistantId);
        schedulePersistAssistants(filtered);
        return filtered;
      });
      setActiveRuns((prev) => {
        if (!prev[assistantId]) return prev;
        const next = { ...prev };
        delete next[assistantId];
        return next;
      });
      setMessagesByAssistant((prev) => {
        const next = { ...prev };
        delete next[assistantId];
        return next;
      });
      clearAssistantDraft(assistantId);
    },
    [clearAssistantDraft, schedulePersistAssistants],
  );

  const refreshBootstrap = useCallback(async () => {
    const uid = userIdRef.current;
    setBootstrapping(true);
    try {
      const payload = await yukiApi.syncBootstrap();
      if (userIdRef.current !== uid) return;
      const sorted = sortAssistants(
        (payload.assistants ?? []).filter((assistant) => !removedAssistantIds.current.has(assistant.id)),
      );
      const activeIds = new Set(sorted.map((assistant) => assistant.id));
      const staleIds = assistantsRef.current
        .filter((assistant) => !activeIds.has(assistant.id))
        .map((assistant) => assistant.id);
      if (staleIds.length > 0) {
        setActiveRuns((prev) => {
          const next = { ...prev };
          let changed = false;
          for (const sid of staleIds) {
            if (next[sid]) {
              delete next[sid];
              changed = true;
            }
          }
          return changed ? next : prev;
        });
      }
      setAssistants((prev) => {
        const existing = new Map(prev.map((assistant) => [assistant.id, assistant]));
        const updated = sortAssistants(sorted.map((assistant) => {
          const local = existing.get(assistant.id);
          if (!local || assistant.last_seq >= local.last_seq) return assistant;
          return {
            ...assistant,
            last_seq: local.last_seq,
            last_read_seq: local.last_read_seq,
            last_message: local.last_message,
            last_message_at: local.last_message_at,
            unread_count: local.unread_count,
          };
        }));
        schedulePersistAssistants(updated);
        return updated;
      });
    } finally {
      if (userIdRef.current === uid) setBootstrapping(false);
    }
  }, [schedulePersistAssistants]);

  const syncMissedDeltas = useCallback(
    async (
      isActive: () => boolean,
      overrideAssistants?: Assistant[],
      overrideMessages?: Record<string, Message[]>,
    ) => {
      const sourceAssistants = overrideAssistants ?? assistantsRef.current;
      if (sourceAssistants.length === 0) return;

      const sourceMessages = overrideMessages ?? messagesRef.current;
      const cursors: Record<string, number> = {};
      for (const a of sourceAssistants) {
        const localMsgs = sourceMessages[a.id] ?? messagesRef.current[a.id] ?? [];
        cursors[a.id] = chatSyncCursor(localMsgs, a.last_seq);
      }
      try {
        await syncChatDeltaPages(cursors, yukiApi.syncDelta, (page) => {
          const deltas = page.filter((delta) => !removedAssistantIds.current.has(delta.assistant_id));
          if (deltas.length === 0) return;

          setMessagesByAssistant((prev) => {
            if (!isActive()) return prev;
            const next = { ...prev };
            for (const d of deltas) {
              if (d.messages?.length && !removedAssistantIds.current.has(d.assistant_id)) {
                for (const m of d.messages) {
                  if (m.client_msg_id) {
                    removeOutboxLocal(m.client_msg_id);
                  }
                }
                const merged = mergeMessages(next[d.assistant_id] ?? [], d.messages);
                next[d.assistant_id] = merged;
                schedulePersistMessages(d.assistant_id, merged);
              }
            }
            return next;
          });

          const byAssistant = new Map(deltas.map((delta) => [delta.assistant_id, delta]));
          const ackTargets: { id: string; seq: number }[] = [];
          setAssistants((prev) => {
            if (!isActive()) return prev;
            const sorted = sortAssistants(
              prev.map((a) => {
                const hit = byAssistant.get(a.id);
                if (!hit) return a;
                const pageLast = hit.messages?.at(-1);
                const latestMsg = pageLast && pageLast.seq >= (a.last_message?.seq ?? 0)
                  ? pageLast
                  : a.last_message;
                const nextLastSeq = Math.max(a.last_seq, hit.last_seq);
                const isActiveOpen = activeChatRef.current === a.id;
                if (isActiveOpen && nextLastSeq > a.last_read_seq) {
                  ackTargets.push({ id: a.id, seq: nextLastSeq });
                }
                const nextReadSeq = isActiveOpen
                  ? Math.max(a.last_read_seq, nextLastSeq)
                  : Math.max(a.last_read_seq, hit.last_read_seq);
                const nextUnread = isActiveOpen
                  ? 0
                  : hit.last_seq >= a.last_seq && hit.last_read_seq >= a.last_read_seq
                    ? hit.unread_count
                    : a.unread_count;
                return {
                  ...a,
                  last_seq: nextLastSeq,
                  last_read_seq: nextReadSeq,
                  unread_count: nextUnread,
                  last_message: latestMsg,
                  last_message_at: latestMsg?.created_at ?? a.last_message_at,
                };
              }),
            );
            schedulePersistAssistants(sorted);
            return sorted;
          });
          for (const target of ackTargets) {
            wsRef.current?.sendAckRead(target.id, target.seq);
            yukiApi.markRead(target.id, target.seq).catch(() => undefined);
          }
        }, isActive);
      } catch {
        // ignore background delta errors
      }
    },
    [removeOutboxLocal, schedulePersistAssistants, schedulePersistMessages],
  );

  const handleWsEvent = useCallback(
    (evt: WSEnvelope) => {
      const aid = evt.assistant_id;
      const data = evt.data ?? {};
      if (aid && evt.type === 'assistant.deleted') {
        removeAssistantLocal(aid);
        return;
      }
      if (aid && removedAssistantIds.current.has(aid)) return;

      if (evt.type === 'message.created' && aid) {
        const msg = data as unknown as Message;
        if (!msg || !msg.id) return;
        if (msg.client_msg_id) {
          removeOutboxLocal(msg.client_msg_id);
        }

        setMessagesByAssistant((prev) => {
          const merged = mergeMessages(prev[aid] ?? [], [msg]);
          schedulePersistMessages(aid, merged);
          return {
            ...prev,
            [aid]: merged,
          };
        });

        const isViewing = activeChatRef.current === aid;
        setAssistants((prev) => {
          const sorted = sortAssistants(
            prev.map((a) => {
              if (a.id !== aid) return a;
              if (msg.seq <= a.last_seq) return a;
              const unreadDelta = msg.role === 'assistant' && !isViewing ? 1 : 0;
              return {
                ...a,
                last_seq: Math.max(a.last_seq, msg.seq),
                last_message: msg,
                last_message_at: msg.created_at,
                unread_count: isViewing ? 0 : a.unread_count + unreadDelta,
              };
            }),
          );
          schedulePersistAssistants(sorted);
          return sorted;
        });

        if (isViewing && msg.seq > 0) {
          wsRef.current?.sendAckRead(aid, msg.seq);
        }
        return;
      }

      if (evt.type === 'assistant.status' && aid) {
        const status = (data.status as AssistantStatus | undefined) ?? 'idle';
        setAssistants((prev) => prev.map((a) => (a.id === aid ? { ...a, status } : a)));
        if (status === 'idle') {
          setActiveRuns((prev) => {
            if (!prev[aid]) return prev;
            const next = { ...prev };
            delete next[aid];
            return next;
          });
        }
        return;
      }

      if (evt.type === 'assistant.unread_updated' && aid) {
        const unread = typeof data.unread_count === 'number' ? data.unread_count : undefined;
        const readSeq = typeof data.last_read_seq === 'number' ? data.last_read_seq : undefined;
        setAssistants((prev) => {
          const updated = prev.map((a) =>
            a.id === aid
              ? {
                  ...a,
                  unread_count: unread ?? a.unread_count,
                  last_read_seq: readSeq ?? a.last_read_seq,
                }
              : a,
          );
          schedulePersistAssistants(updated);
          return updated;
        });
        return;
      }

      if (evt.type === 'run.started' && aid) {
        const runId = typeof data.run_id === 'string' ? data.run_id : '';
        if (runId) {
          setActiveRuns((prev) => ({ ...prev, [aid]: { runId, toolName: null } }));
        }
        return;
      }

      if (evt.type === 'run.tool.started' && aid) {
        const toolName = typeof data.tool_name === 'string' ? data.tool_name : null;
        const runId = typeof data.run_id === 'string' ? data.run_id : '';
        setActiveRuns((prev) => ({
          ...prev,
          [aid]: { runId: runId || prev[aid]?.runId || '', toolName },
        }));
        return;
      }

      if (evt.type === 'run.tool.finished' && aid) {
        setActiveRuns((prev) => {
          if (!prev[aid]) return prev;
          return { ...prev, [aid]: { ...prev[aid], toolName: null } };
        });
        return;
      }

      if (
        (evt.type === 'run.completed' ||
          evt.type === 'run.failed' ||
          evt.type === 'run.cancelled' ||
          evt.type === 'run.force_stopped') &&
        aid
      ) {
        setActiveRuns((prev) => {
          if (!prev[aid]) return prev;
          const next = { ...prev };
          delete next[aid];
          return next;
        });
        setAssistants((prev) => prev.map((a) => (a.id === aid ? { ...a, status: 'idle' } : a)));
        if (evt.type === 'run.failed') {
          const runStatus = typeof data.status === 'string' ? data.status.toLowerCase() : '';
          const runErr = typeof data.error === 'string' ? data.error.toLowerCase() : '';
          const isCreditErr =
            runStatus === 'insufficient_credits' ||
            runErr.includes('insufficient_credits') ||
            runErr.includes('insufficient credits');
          const isFrozenErr =
            runErr.includes('credit_account_frozen') || runErr.includes('credit account is frozen');
          if (isCreditErr) {
            showAppToast(t('chat.runFailedCredits'), 'error', 3600);
          } else if (isFrozenErr) {
            showAppToast(t('error.creditFrozen'), 'error', 3600);
          } else if (activeChatRef.current === aid) {
            showAppToast(t('chat.runFailed'), 'error', 3200);
          }
        }
      }
    },
    [removeAssistantLocal, removeOutboxLocal, schedulePersistAssistants, schedulePersistMessages],
  );

  const userId = user?.id ?? null;

  // Hydrate encrypted SQLite DB whenever user + localDbKey are available (instant offline cold start
  // and instant history unlock right after re-logging in online).
  useEffect(() => {
    if (!userId || !localDbKey) {
      if (!userId) {
        void closeUserChatDB();
      }
      return;
    }

    const uid = userId;
    let active = true;
    const isActive = () => active && userIdRef.current === uid;

    hydrateChatDB(uid, localDbKey, DEFAULT_LOCAL_PAGE_SIZE)
      .then((cached) => {
        if (!isActive()) return;
        if (!serverBootstrappedRef.current && cached.assistants.length > 0) {
          setAssistants(
            sortAssistants(
              cached.assistants.filter((assistant) => !removedAssistantIds.current.has(assistant.id)),
            ),
          );
        } else if (serverBootstrappedRef.current && assistantsRef.current.length > 0) {
          void saveAssistantsToDB(uid, assistantsRef.current);
        }

        const cachedMsgIds = Object.keys(cached.messagesByAssistant);
        const confirmedClientIds = new Set<string>();
        for (const aid of cachedMsgIds) {
          for (const msg of cached.messagesByAssistant[aid] ?? []) {
            if (msg.client_msg_id && msg.seq > 0) {
              confirmedClientIds.add(msg.client_msg_id);
            }
          }
        }
        for (const list of Object.values(messagesRef.current)) {
          for (const msg of list) {
            if (msg.client_msg_id && !msg._optimistic && msg.seq > 0) {
              confirmedClientIds.add(msg.client_msg_id);
            }
          }
        }

        const pendingOutbox: OutboxRecord[] = [];
        for (const rec of cached.outbox ?? []) {
          if (removedAssistantIds.current.has(rec.assistant_id) || confirmedClientIds.has(rec.client_msg_id)) {
            void deleteOutboxMessageFromDB(uid, rec.client_msg_id);
            continue;
          }
          pendingOutbox.push(rec);
        }
        if (pendingOutbox.length > 0) {
          const existingIds = new Set(outboxRef.current.map((r) => r.client_msg_id));
          outboxRef.current = [
            ...outboxRef.current,
            ...pendingOutbox.filter((r) => !existingIds.has(r.client_msg_id)),
          ];
        }

        if (cachedMsgIds.length > 0 || pendingOutbox.length > 0) {
          setMessagesByAssistant((prev) => {
            const next = { ...prev };
            for (const aid of cachedMsgIds) {
              if (
                !removedAssistantIds.current.has(aid) &&
                (!serverBootstrappedRef.current ||
                  assistantsRef.current.some((assistant) => assistant.id === aid))
              ) {
                next[aid] = mergeMessages(cached.messagesByAssistant[aid] ?? [], next[aid] ?? []);
              }
            }
            for (const rec of pendingOutbox) {
              const optimisticMsg = outboxRecordToOptimisticMessage(rec, uid);
              next[rec.assistant_id] = mergeMessages(next[rec.assistant_id] ?? [], [optimisticMsg]);
            }
            return next;
          });
        }

        if (Object.keys(cached.draftsByAssistant ?? {}).length > 0) {
          setDraftsByAssistant((prev) => {
            const next = { ...prev };
            for (const [aid, draft] of Object.entries(cached.draftsByAssistant)) {
              if (!removedAssistantIds.current.has(aid) && !next[aid]) {
                next[aid] = draft;
              }
            }
            return next;
          });
        }

        if (pendingOutbox.length > 0 && wsStateRef.current === 'connected') {
          void flushOutbox();
        }

        // If bootstrap already arrived, delta-sync any gap between local SQLite and server last_seq.
        if (serverBootstrappedRef.current && assistantsRef.current.length > 0) {
          const hasGap = assistantsRef.current.some((a) => {
            const localMsgs = cached.messagesByAssistant[a.id];
            if (!localMsgs || localMsgs.length === 0) return false;
            return chatSyncCursor(localMsgs, a.last_seq) < a.last_seq;
          });
          if (hasGap) {
            void syncMissedDeltas(isActive, assistantsRef.current, cached.messagesByAssistant);
          }
        }
      })
      .catch(() => undefined);

    return () => {
      active = false;
    };
  }, [userId, localDbKey, syncMissedDeltas, flushOutbox]);

  useEffect(() => {
    if (!userId) {
      clearPendingPersistTimers();
      serverBootstrappedRef.current = false;
      wsRef.current?.stop();
      wsRef.current = null;
      setActiveNotificationChatId(null);
      resetPushTokenSyncState();
      return;
    }

    const uid = userId;
    removedAssistantIds.current.clear();
    serverBootstrappedRef.current = false;
    let active = true;
    let reconnectSnapshot: { assistants: Assistant[]; messages: Record<string, Message[]> } | undefined;
    const isActive = () => active && userIdRef.current === uid;

    // Pull authoritative Bootstrap and reconcile any gap against locally hydrated SQLite messages.
    yukiApi
      .syncBootstrap()
      .then((payload) => {
        if (!active) return;
        const sorted = sortAssistants(
          (payload.assistants ?? []).filter((assistant) => !removedAssistantIds.current.has(assistant.id)),
        );
        serverBootstrappedRef.current = true;
        setAssistants(sorted);
        void saveAssistantsToDB(uid, sorted);

        const localMsgsMap = messagesRef.current;
        const hasGap = sorted.some((a) => {
          const localMsgs = localMsgsMap[a.id];
          if (!localMsgs || localMsgs.length === 0) return false;
          return chatSyncCursor(localMsgs, a.last_seq) < a.last_seq;
        });
        if (hasGap) {
          void syncMissedDeltas(isActive, sorted, localMsgsMap);
        }
      })
      .catch(() => undefined);

    const ws = new YukiWsClient({
      onEvent: handleWsEvent,
      onStateChange: (state) => {
        wsStateRef.current = state;
        if (state === 'reconnecting' && !reconnectSnapshot) {
          reconnectSnapshot = {
            assistants: assistantsRef.current,
            messages: messagesRef.current,
          };
        }
        setWsState(state);
      },
      onConnected: (reconnected) => {
        if (reconnected) {
          void refreshBootstrap().catch(() => undefined);
        }
        const snapshot = reconnectSnapshot;
        reconnectSnapshot = undefined;
        void syncMissedDeltas(isActive, snapshot?.assistants.length ? snapshot.assistants : undefined, snapshot?.messages);
        void flushOutbox();
      },
    });
    wsRef.current = ws;
    ws.start();

    const appSub = AppState.addEventListener('change', (nextState) => {
      if (nextState === 'active') {
        ws.ensureAlive();
        void refreshBootstrap().catch(() => undefined);
        void syncMissedDeltas(isActive);
        void flushOutbox();
      }
    });

    return () => {
      active = false;
      serverBootstrappedRef.current = false;
      outboxRef.current = [];
      wsStateRef.current = 'disconnected';
      clearPendingPersistTimers();
      appSub.remove();
      ws.stop();
      wsRef.current = null;
      setAssistants([]);
      setMessagesByAssistant({});
      setDraftsByAssistant({});
      setActiveRuns({});
      setWsState('disconnected');
    };
  }, [userId, handleWsEvent, refreshBootstrap, syncMissedDeltas, clearPendingPersistTimers, flushOutbox]);

  const loadMessages = useCallback(
    async (assistantId: string, beforeSeq?: number) => {
      const uid = userIdRef.current;
      const localPage =
        uid && localDbKeyRef.current
          ? await loadMessagesPageFromDB(uid, assistantId, beforeSeq, DEFAULT_LOCAL_PAGE_SIZE)
          : [];
      if (removedAssistantIds.current.has(assistantId)) return [];

      if (localPage.length > 0) {
        setMessagesByAssistant((prev) => ({
          ...prev,
          [assistantId]: mergeMessages(prev[assistantId] ?? [], localPage),
        }));
      }

      // If paginating older history and SQLite holds a contiguous full page immediately below beforeSeq,
      // serve straight from local encrypted SQLite without hitting the network.
      if (
        beforeSeq !== undefined &&
        localPage.length >= DEFAULT_LOCAL_PAGE_SIZE &&
        localPage[localPage.length - 1]?.seq === beforeSeq - 1 &&
        localPage[0]?.seq === beforeSeq - localPage.length
      ) {
        return localPage;
      }

      try {
        const res = await yukiApi.listMessages(assistantId, {
          before_seq: beforeSeq,
          limit: DEFAULT_LOCAL_PAGE_SIZE,
        });
        if (removedAssistantIds.current.has(assistantId)) return [];
        const list = res.items ?? [];
        if (uid && list.length > 0) {
          void upsertMessagesToDB(uid, assistantId, list);
        }
        setMessagesByAssistant((prev) => {
          const merged = mergeMessages(prev[assistantId] ?? [], list);
          return {
            ...prev,
            [assistantId]: merged,
          };
        });
        return list.length > 0 ? list : localPage;
      } catch (err) {
        if (localPage.length > 0) {
          return localPage;
        }
        throw err;
      }
    },
    [],
  );

  const searchMessages = useCallback(
    async (query: string, assistantId?: string, limit = 50): Promise<MessageSearchHit[]> => {
      const trimmed = query.trim();
      if (!trimmed) return [];
      const uid = userIdRef.current;

      const byKey = new Map<string, MessageSearchHit>();
      if (uid && localDbKeyRef.current) {
        const dbHits = await searchMessagesInDB(uid, trimmed, { assistantId, limit });
        for (const hit of dbHits) {
          if (removedAssistantIds.current.has(hit.assistant_id)) continue;
          byKey.set(`${hit.assistant_id}:${hit.seq}`, hit);
        }
      }

      // Also scan in-memory messages (covers web platform & newly received messages before debounce flush)
      const qLower = trimmed.toLowerCase();
      const targetIds = assistantId ? [assistantId] : Object.keys(messagesRef.current);
      for (const aid of targetIds) {
        if (removedAssistantIds.current.has(aid)) continue;
        const list = messagesRef.current[aid] ?? [];
        for (const msg of list) {
          if (!msg.seq || msg.seq <= 0 || msg._optimistic) continue;
          const key = `${aid}:${Math.floor(msg.seq)}`;
          if (byKey.has(key)) continue;
          const text = msg.content_text ?? '';
          if (text.toLowerCase().includes(qLower)) {
            byKey.set(key, {
              assistant_id: aid,
              seq: Math.floor(msg.seq),
              message: msg,
              snippet: extractSearchSnippet(text, trimmed),
            });
          }
        }
      }

      return Array.from(byKey.values())
        .sort((a, b) => {
          const tDiff = new Date(b.message.created_at).getTime() - new Date(a.message.created_at).getTime();
          if (tDiff !== 0) return tDiff;
          return b.seq - a.seq;
        })
        .slice(0, limit);
    },
    [],
  );

  const ensureMessageSeqLoaded = useCallback(
    async (assistantId: string, targetSeq: number): Promise<boolean> => {
      const seq = Math.floor(targetSeq);
      if (!assistantId || seq <= 0) return false;

      const hasSeq = (list: Message[] | undefined) =>
        Boolean(list?.some((m) => m.seq > 0 && Math.floor(m.seq) === seq));

      if (hasSeq(messagesRef.current[assistantId])) return true;

      const uid = userIdRef.current;
      if (uid && localDbKeyRef.current) {
        const localSlice = await loadMessagesFromSeqInDB(uid, assistantId, Math.max(1, seq - 10), 240);
        if (localSlice.length > 0) {
          setMessagesByAssistant((prev) => ({
            ...prev,
            [assistantId]: mergeMessages(prev[assistantId] ?? [], localSlice),
          }));
          if (hasSeq(localSlice)) return true;
        }
      }

      // Fallback: page backwards from network up to 5 pages
      for (let attempt = 0; attempt < 5; attempt += 1) {
        const current = messagesRef.current[assistantId] ?? [];
        if (hasSeq(current)) return true;
        const oldest = current.find((m) => m.seq > 0);
        const beforeSeq = oldest ? Math.floor(oldest.seq) : undefined;
        if (beforeSeq !== undefined && beforeSeq <= seq) break;
        const page = await loadMessages(assistantId, beforeSeq).catch(() => []);
        if (page.length === 0) break;
        if (hasSeq(page)) return true;
      }

      return hasSeq(messagesRef.current[assistantId]);
    },
    [loadMessages],
  );

  const sendMessage = useCallback(
    async (assistantId: string, text: string, parts?: MessagePart[], replyToSeq?: number) => {
      const clientMsgId = `m-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 9)}`;
      const nowIso = new Date().toISOString();

      const resolvedParts: MessagePart[] = parts && parts.length > 0 ? parts : [{ type: 'text', text }];
      const optimistic: Message = {
        id: clientMsgId,
        user_id: userIdRef.current ?? '',
        assistant_id: assistantId,
        seq: 0,
        client_msg_id: clientMsgId,
        role: 'user',
        sender_type: 'user',
        content_text: text,
        parts: resolvedParts,
        reply_to_seq: replyToSeq ?? null,
        created_at: nowIso,
        updated_at: nowIso,
        _optimistic: true,
      };

      upsertOutboxLocal({
        client_msg_id: clientMsgId,
        assistant_id: assistantId,
        content_text: text,
        parts: resolvedParts,
        reply_to_seq: replyToSeq ?? null,
        status: 'pending',
        retryable: true,
        error_text: null,
        created_at: nowIso,
      });

      setMessagesByAssistant((prev) => ({
        ...prev,
        [assistantId]: mergeMessages(prev[assistantId] ?? [], [optimistic]),
      }));

      try {
        const persisted = await yukiApi.sendMessage(assistantId, {
          client_msg_id: clientMsgId,
          content_text: text,
          parts,
          reply_to_seq: replyToSeq,
        });
        removeOutboxLocal(clientMsgId);
        setMessagesByAssistant((prev) => {
          const merged = mergeMessages(prev[assistantId] ?? [], [persisted]);
          schedulePersistMessages(assistantId, merged);
          return {
            ...prev,
            [assistantId]: merged,
          };
        });
        setAssistants((prev) => {
          const sorted = sortAssistants(
            prev.map((a) =>
              a.id === assistantId
                ? {
                    ...a,
                    last_seq: Math.max(a.last_seq, persisted.seq),
                    last_message: persisted,
                    last_message_at: persisted.created_at,
                  }
                : a,
            ),
          );
          schedulePersistAssistants(sorted);
          return sorted;
        });
        return persisted;
      } catch (err) {
        const retryable = isRetryableSendError(err);
        const errMsg = err instanceof ApiError ? err.message : null;
        updateOutboxLocal(clientMsgId, 'failed', retryable, errMsg);
        setMessagesByAssistant((prev) => ({
          ...prev,
          [assistantId]: (prev[assistantId] ?? []).map((m) =>
            m.client_msg_id === clientMsgId ? { ...m, _failed: true } : m,
          ),
        }));
        throw err;
      }
    },
    [removeOutboxLocal, schedulePersistAssistants, schedulePersistMessages, updateOutboxLocal, upsertOutboxLocal],
  );

  const retryMessage = useCallback(
    async (assistantId: string, optimisticId: string) => {
      const failed = (messagesRef.current[assistantId] ?? []).find((m) => m.id === optimisticId);
      if (!failed || !failed.client_msg_id) return;

      updateOutboxLocal(failed.client_msg_id, 'pending', true, null);
      setMessagesByAssistant((prev) => ({
        ...prev,
        [assistantId]: (prev[assistantId] ?? []).map((m) =>
          m.id === optimisticId ? { ...m, _failed: false } : m,
        ),
      }));

      try {
        const persisted = await yukiApi.sendMessage(assistantId, {
          client_msg_id: failed.client_msg_id,
          content_text: failed.content_text,
          parts: failed.parts,
          reply_to_seq: failed.reply_to_seq ?? undefined,
        });
        removeOutboxLocal(failed.client_msg_id);
        setMessagesByAssistant((prev) => {
          const merged = mergeMessages(prev[assistantId] ?? [], [persisted]);
          schedulePersistMessages(assistantId, merged);
          return {
            ...prev,
            [assistantId]: merged,
          };
        });
        setAssistants((prev) => {
          const sorted = sortAssistants(
            prev.map((a) =>
              a.id === assistantId
                ? {
                    ...a,
                    last_seq: Math.max(a.last_seq, persisted.seq),
                    last_message: persisted,
                    last_message_at: persisted.created_at,
                  }
                : a,
            ),
          );
          schedulePersistAssistants(sorted);
          return sorted;
        });
      } catch (err) {
        const retryable = isRetryableSendError(err);
        const errMsg = err instanceof ApiError ? err.message : null;
        updateOutboxLocal(failed.client_msg_id, 'failed', retryable, errMsg);
        setMessagesByAssistant((prev) => ({
          ...prev,
          [assistantId]: (prev[assistantId] ?? []).map((m) =>
            m.id === optimisticId ? { ...m, _failed: true } : m,
          ),
        }));
        showAppToast(err instanceof ApiError ? err.message : t('chat.sendFailedTip'), 'error');
      }
    },
    [removeOutboxLocal, schedulePersistAssistants, schedulePersistMessages, updateOutboxLocal],
  );

  const discardFailedMessage = useCallback(
    (assistantId: string, optimisticId: string) => {
      const target = (messagesRef.current[assistantId] ?? []).find((m) => m.id === optimisticId);
      if (target?.client_msg_id) {
        removeOutboxLocal(target.client_msg_id);
      } else {
        removeOutboxLocal(optimisticId);
      }
      setMessagesByAssistant((prev) => {
        const list = prev[assistantId];
        if (!list) return prev;
        return {
          ...prev,
          [assistantId]: list.filter((m) => m.id !== optimisticId),
        };
      });
    },
    [removeOutboxLocal],
  );

  const markRead = useCallback(
    (assistantId: string, seq: number) => {
      if (seq <= 0) return;
      setAssistants((prev) => {
        const updated = prev.map((a) =>
          a.id === assistantId
            ? { ...a, last_read_seq: Math.max(a.last_read_seq, seq), unread_count: 0 }
            : a,
        );
        schedulePersistAssistants(updated);
        return updated;
      });
      wsRef.current?.sendAckRead(assistantId, seq);
      yukiApi.markRead(assistantId, seq).catch(() => undefined);
    },
    [schedulePersistAssistants],
  );

  const cancelActiveRun = useCallback(
    async (assistantId: string) => {
      const meta = activeRuns[assistantId];
      if (!meta?.runId) return;
      await yukiApi.cancelRun(meta.runId);
    },
    [activeRuns],
  );

  const upsertAssistantLocal = useCallback(
    (assistant: Assistant) => {
      if (removedAssistantIds.current.has(assistant.id)) return;
      setAssistants((prev) => {
        const exists = prev.some((a) => a.id === assistant.id);
        const next = exists
          ? prev.map((a) => (a.id === assistant.id ? { ...a, ...assistant } : a))
          : [assistant, ...prev];
        const sorted = sortAssistants(next);
        schedulePersistAssistants(sorted);
        return sorted;
      });
    },
    [schedulePersistAssistants],
  );

  const totalUnread = useMemo(
    () => assistants.reduce((sum, a) => sum + (a.archived ? 0 : Math.max(0, a.unread_count || 0)), 0),
    [assistants],
  );

  const value = useMemo<ChatContextValue>(
    () => ({
      assistants,
      bootstrapping,
      wsState,
      totalUnread,
      messagesByAssistant,
      draftsByAssistant,
      activeRuns,
      refreshBootstrap,
      loadMessages,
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
      assistants,
      bootstrapping,
      wsState,
      totalUnread,
      messagesByAssistant,
      draftsByAssistant,
      activeRuns,
      refreshBootstrap,
      loadMessages,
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

  return <ChatContext.Provider value={value}>{children}</ChatContext.Provider>;
}

export function useChat() {
  const ctx = useContext(ChatContext);
  if (!ctx) throw new Error('useChat must be used inside ChatProvider');
  return ctx;
}
