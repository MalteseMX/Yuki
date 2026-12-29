import type { Dispatch, MutableRefObject, SetStateAction } from 'react';
import { normalizeApprovalEvent } from '@yuki/core/formatters';
import { mergeMessages, sortAssistants } from '@yuki/core/sync';
import { showAppToast } from '@/components/glass/toast-host';
import { translate as t } from '@/lib/i18n';
import type {
  Assistant,
  AssistantStatus,
  Message,
  ToolApproval,
  WSEnvelope,
} from '@/lib/types/api';
import type { YukiWsClient } from '@/lib/ws/client';
import type { ActiveRunMeta } from '@/stores/chat-store-types';

export interface AppChatWsDeps {
  removedAssistantIds: MutableRefObject<Set<string>>;
  activeChatRef: MutableRefObject<string | null>;
  wsRef: MutableRefObject<YukiWsClient | null>;
  setAssistants: Dispatch<SetStateAction<Assistant[]>>;
  setMessagesByAssistant: Dispatch<SetStateAction<Record<string, Message[]>>>;
  setActiveRuns: Dispatch<SetStateAction<Record<string, ActiveRunMeta>>>;
  setApprovalsByAssistant: Dispatch<SetStateAction<Record<string, ToolApproval[]>>>;
  removeAssistantLocal: (assistantId: string) => void;
  removeOutboxLocal: (clientMsgId: string) => void;
  schedulePersistAssistants: (nextAssistants: Assistant[]) => void;
  schedulePersistMessages: (assistantId: string, nextMessages: Message[]) => void;
}

export function applyAppChatWsEvent(evt: WSEnvelope, deps: AppChatWsDeps): void {
  const aid = evt.assistantId;
  const data = evt.data ?? {};
  if (aid && evt.type === 'assistant.deleted') {
    deps.removeAssistantLocal(aid);
    return;
  }
  if (aid && deps.removedAssistantIds.current.has(aid)) return;

  if (evt.type === 'message.created' && aid) {
    const msg = data as unknown as Message;
    if (!msg || !msg.id) return;
    if (msg.clientMsgId) {
      deps.removeOutboxLocal(msg.clientMsgId);
    }

    deps.setMessagesByAssistant((prev) => {
      const merged = mergeMessages(prev[aid] ?? [], [msg]);
      deps.schedulePersistMessages(aid, merged);
      return { ...prev, [aid]: merged };
    });

    const isViewing = deps.activeChatRef.current === aid;
    deps.setAssistants((prev) => {
      const sorted = sortAssistants(
        prev.map((a) => {
          if (a.id !== aid) return a;
          if (msg.seq <= a.lastSeq) return a;
          const unreadDelta = msg.role === 'assistant' && !isViewing ? 1 : 0;
          return {
            ...a,
            lastSeq: Math.max(a.lastSeq, msg.seq),
            lastMessage: msg,
            lastMessageAt: msg.createdAt,
            unreadCount: isViewing ? 0 : a.unreadCount + unreadDelta,
          };
        }),
      );
      deps.schedulePersistAssistants(sorted);
      return sorted;
    });

    if (isViewing && msg.seq > 0) {
      deps.wsRef.current?.sendAckRead(aid, msg.seq);
    }
    return;
  }

  if (evt.type === 'assistant.status' && aid) {
    const status = (data.status as AssistantStatus | undefined) ?? 'idle';
    deps.setAssistants((prev) => prev.map((a) => (a.id === aid ? { ...a, status } : a)));
    if (status === 'idle') {
      deps.setActiveRuns((prev) => {
        if (!prev[aid]) return prev;
        const next = { ...prev };
        delete next[aid];
        return next;
      });
    }
    return;
  }

  if (evt.type === 'assistant.unread_updated' && aid) {
    const unread = typeof data.unreadCount === 'number' ? data.unreadCount : undefined;
    const readSeq = typeof data.lastReadSeq === 'number' ? data.lastReadSeq : undefined;
    deps.setAssistants((prev) => {
      const updated = prev.map((a) =>
        a.id === aid
          ? {
              ...a,
              unreadCount: unread ?? a.unreadCount,
              lastReadSeq: readSeq ?? a.lastReadSeq,
            }
          : a,
      );
      deps.schedulePersistAssistants(updated);
      return updated;
    });
    return;
  }

  if (evt.type === 'run.started' && aid) {
    const runId = typeof data.runId === 'string' ? data.runId : '';
    if (runId) {
      deps.setActiveRuns((prev) => ({ ...prev, [aid]: { runId, toolName: null } }));
    }
    return;
  }

  if (evt.type === 'run.tool.started' && aid) {
    const toolName = typeof data.toolName === 'string' ? data.toolName : null;
    const runId = typeof data.runId === 'string' ? data.runId : '';
    deps.setActiveRuns((prev) => ({
      ...prev,
      [aid]: { runId: runId || prev[aid]?.runId || '', toolName },
    }));
    return;
  }

  if (evt.type === 'run.tool.finished' && aid) {
    deps.setActiveRuns((prev) => {
      if (!prev[aid]) return prev;
      return { ...prev, [aid]: { ...prev[aid], toolName: null } };
    });
    return;
  }

  if (evt.type === 'approval.requested') {
    const approval = normalizeApprovalEvent(data, aid);
    if (approval && !deps.removedAssistantIds.current.has(approval.assistantId)) {
      const targetAid = approval.assistantId;
      deps.setApprovalsByAssistant((prev) => {
        const list = prev[targetAid] ?? [];
        const next = list.some((x) => x.id === approval.id)
          ? list.map((x) => (x.id === approval.id ? approval : x))
          : [approval, ...list];
        return { ...prev, [targetAid]: next };
      });
    }
    return;
  }

  if (evt.type === 'approval.resolved') {
    const resolved = normalizeApprovalEvent(data, aid);
    const approvalId =
      resolved?.id ||
      (typeof data.approvalId === 'string'
        ? data.approvalId
        : typeof data.id === 'string'
          ? data.id
          : '');
    const targetAid = resolved?.assistantId || aid;
    if (targetAid && approvalId) {
      deps.setApprovalsByAssistant((prev) => {
        const list = prev[targetAid];
        if (!list) return prev;
        return { ...prev, [targetAid]: list.filter((x) => x.id !== approvalId) };
      });
    }
    return;
  }

  if (
    (evt.type === 'run.completed' ||
      evt.type === 'run.failed' ||
      evt.type === 'run.cancelled' ||
      evt.type === 'run.force_stopped') &&
    aid
  ) {
    deps.setActiveRuns((prev) => {
      if (!prev[aid]) return prev;
      const next = { ...prev };
      delete next[aid];
      return next;
    });
    deps.setAssistants((prev) => prev.map((a) => (a.id === aid ? { ...a, status: 'idle' } : a)));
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
      } else if (deps.activeChatRef.current === aid) {
        showAppToast(t('chat.runFailed'), 'error', 3200);
      }
    }
  }
}
