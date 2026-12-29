import type { ChatDraft, DraftAttachment, MessageSearchHit } from '@/lib/storage/chat-db';
import type { Assistant, Message, MessagePart, ToolApproval } from '@/lib/types/api';
import type { WsConnectionState } from '@/lib/ws/client';

export interface ActiveRunMeta {
  runId: string;
  toolName?: string | null;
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

export type ChatContextValue = ChatAssistantsValue &
  ChatTimelineValue &
  ChatDraftsValue &
  ChatActionsValue;
