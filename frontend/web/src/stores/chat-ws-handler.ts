import type { Dispatch, MutableRefObject, SetStateAction } from 'react';
import {
  normalizeApprovalEvent,
  type Assistant,
  type AssistantStatus,
  type Message,
  type ToolApproval,
  type WSEnvelope,
} from '@yuki/core';
import type { ActiveRunMeta } from '@/stores/chat-context-types.ts';

export interface WebChatWsDeps {
  activeChatRef: MutableRefObject<string | null>;
  setAssistants: Dispatch<SetStateAction<Assistant[]>>;
  setActiveRuns: Dispatch<SetStateAction<Record<string, ActiveRunMeta>>>;
  setApprovalsByAssistant: Dispatch<SetStateAction<Record<string, ToolApproval[]>>>;
  applyIncomingMessage: (assistantId: string, msg: Message) => void;
  upsertAssistantLocal: (assistant: Assistant) => void;
  removeAssistantLocal: (assistantId: string) => void;
}

export function applyWebChatWsEvent(env: WSEnvelope, deps: WebChatWsDeps): void {
  const data = env.data ?? {};
  const assistantId =
    env.assistantId || (typeof data.assistantId === 'string' ? data.assistantId : '');

  switch (env.type) {
    case 'message.created':
    case 'message.updated': {
      const msg = (data.message ?? data) as Message;
      const aid = msg.assistantId || assistantId;
      if (aid && msg.id) {
        deps.applyIncomingMessage(aid, msg);
      }
      break;
    }
    case 'assistant.status': {
      const status = data.status as AssistantStatus | undefined;
      const runId = typeof data.runId === 'string' ? data.runId : '';
      const toolName = typeof data.toolName === 'string' ? data.toolName : null;
      if (assistantId && status) {
        deps.setAssistants((prev) =>
          prev.map((a) => (a.id === assistantId ? { ...a, status } : a)),
        );
        if (status === 'idle') {
          deps.setActiveRuns((prev) => {
            if (!prev[assistantId]) return prev;
            const next = { ...prev };
            delete next[assistantId];
            return next;
          });
        } else {
          deps.setActiveRuns((prev) => ({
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
        deps.setActiveRuns((prev) => ({ ...prev, [assistantId]: { runId } }));
        deps.setAssistants((prev) =>
          prev.map((a) => (a.id === assistantId ? { ...a, status: 'typing' } : a)),
        );
      }
      break;
    }
    case 'run.tool.started': {
      const toolName = typeof data.toolName === 'string' ? data.toolName : null;
      const runId = typeof data.runId === 'string' ? data.runId : '';
      if (assistantId) {
        deps.setActiveRuns((prev) => ({
          ...prev,
          [assistantId]: { runId: runId || prev[assistantId]?.runId || '', toolName },
        }));
      }
      break;
    }
    case 'run.tool.finished': {
      if (assistantId) {
        deps.setActiveRuns((prev) => {
          if (!prev[assistantId]) return prev;
          return { ...prev, [assistantId]: { ...prev[assistantId], toolName: null } };
        });
      }
      break;
    }
    case 'run.completed':
    case 'run.failed':
    case 'run.cancelled':
    case 'run.force_stopped': {
      if (assistantId) {
        deps.setActiveRuns((prev) => {
          const next = { ...prev };
          delete next[assistantId];
          return next;
        });
        deps.setAssistants((prev) =>
          prev.map((a) => (a.id === assistantId ? { ...a, status: 'idle' } : a)),
        );
      }
      break;
    }
    case 'approval.requested': {
      const approval = normalizeApprovalEvent(data, assistantId);
      if (approval) {
        const aid = approval.assistantId;
        deps.setApprovalsByAssistant((prev) => {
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
        deps.setApprovalsByAssistant((prev) => ({
          ...prev,
          [aid]: (prev[aid] ?? []).filter((x) => x.id !== approvalId),
        }));
      }
      break;
    }
    case 'assistant.updated': {
      const updated = (data.assistant ?? data) as Assistant;
      if (updated?.id) deps.upsertAssistantLocal(updated);
      break;
    }
    case 'assistant.deleted': {
      if (assistantId) deps.removeAssistantLocal(assistantId);
      break;
    }
    case 'unread.updated':
    case 'assistant.unread_updated': {
      const unreadCount = typeof data.unreadCount === 'number' ? data.unreadCount : undefined;
      const lastReadSeq = typeof data.lastReadSeq === 'number' ? data.lastReadSeq : undefined;
      if (assistantId && (unreadCount !== undefined || lastReadSeq !== undefined)) {
        deps.setAssistants((prev) =>
          prev.map((a) =>
            a.id === assistantId
              ? {
                  ...a,
                  unreadCount:
                    deps.activeChatRef.current === assistantId
                      ? 0
                      : (unreadCount ?? a.unreadCount),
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
}
