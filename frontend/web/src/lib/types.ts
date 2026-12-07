export interface ApiErrorBody {
  code: string;
  message: string;
  fields: Array<{ field: string; message: string }>;
}

export interface ApiEnvelope<T> {
  requestId: string;
  data: T | null;
  error: ApiErrorBody | null;
}

export interface TokenPair {
  accessToken: string;
  refreshToken: string;
  expiresInSeconds: number;
}

export interface UserProfile {
  id: string;
  email: string;
  displayName: string;
  timezone: string;
  status: string;
}

export interface CreditAccountView {
  userId: string;
  balanceMicros: number;
  reservedMicros: number;
  availableMicros: number;
  frozen: boolean;
  updatedAt: string;
}

export type ReasoningEffort = 'none' | 'low' | 'medium' | 'high' | 'xhigh' | 'max';

export interface Folder {
  id: string;
  userId: string;
  name: string;
  icon: string;
  sortOrder: number;
  createdAt: string;
  updatedAt: string;
}

export interface Conversation {
  id: string;
  userId: string;
  folderId: string | null;
  title: string;
  defaultAgentProfileId: string | null;
  modelName: string;
  reasoningEffort: ReasoningEffort;
  currentEpoch: number;
  lastInjectedCoreRev: number;
  lastSeq: number;
  pinned: boolean;
  archivedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface MessagePart {
  type: 'text' | 'reasoning' | 'tool_call' | 'image' | 'file' | string;
  text?: string;
  summary?: string;
  tool_call_id?: string;
  tool_name?: string;
  status?: string;
  duration_ms?: number;
  arguments_preview?: string;
  result_preview?: string;
  asset_id?: string;
}

export interface Message {
  id: string;
  userId: string;
  conversationId: string;
  runId: string | null;
  seq: number;
  role: 'user' | 'assistant' | 'system' | 'USER' | 'ASSISTANT' | 'SYSTEM';
  contentText: string;
  partsJson: { raw: string } | string;
  createdAt: string;
}

export interface PostMessageResult {
  message: Message;
  runId: string;
  steering: boolean;
  streamUrl: string;
}

export interface ContextStatus {
  conversationId: string;
  currentEpoch: number;
  lastInjectedCoreRev: number;
  estimatedTokens: number;
  compactThresholdTokens: number;
  maxInputTokens: number;
  usageRatio: number;
  activeRunId: string | null;
}

export interface WorkspaceTreeNode {
  id: string;
  path: string;
  parentPath: string;
  name: string;
  nodeType: 'FILE' | 'DIRECTORY' | 'file' | 'directory';
  mimeType: string;
  sizeBytes: number;
  etag: string;
  version: number;
  updatedAt: string;
  hasChildren: boolean;
  children: WorkspaceTreeNode[];
}

export interface WorkspaceFileView {
  path: string;
  name: string;
  mimeType: string;
  sizeBytes: number;
  etag: string;
  version: number;
  updatedAt: string;
  isText: boolean;
  content: string;
}

export interface WorkspaceSearchHit {
  node: {
    id: string;
    path: string;
    name: string;
    nodeType: string;
    mimeType: string;
    updatedAt: string;
  };
  lineNumber: number;
  snippet: string;
}

export function isDirectoryNode(nodeType: string): boolean {
  return nodeType.toLowerCase() === 'directory';
}

export function parseMessageParts(partsJson: Message['partsJson']): MessagePart[] {
  const raw = typeof partsJson === 'string' ? partsJson : partsJson?.raw ?? '[]';
  try {
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}
