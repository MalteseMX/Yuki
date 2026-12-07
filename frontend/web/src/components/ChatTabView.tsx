import { useEffect, useRef, useState, type KeyboardEvent } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowUp,
  Check,
  ChevronDown,
  Copy,
  Paperclip,
  Sparkles,
  Square,
} from 'lucide-react';
import yukiLogo from '@/assets/logo.svg';
import { api, ApiClientError } from '@/lib/api';
import { subscribeSse } from '@/lib/sse';
import {
  parseMessageParts,
  type Message,
  type ReasoningEffort,
} from '@/lib/types';
import { MarkdownRenderer } from '@/components/MarkdownRenderer';
import { ToolCallCard, type ToolCallItem } from '@/components/ToolCallCard';
import { useWorkbenchStore, type WorkbenchTab } from '@/store/workbenchStore';

const MODELS = ['gpt-5.2', 'gpt-5-mini', 'deepseek-v4.1-flash', 'claude-sonnet-4'];
const EFFORTS: Array<{ value: ReasoningEffort; label: string }> = [
  { value: 'low', label: '低' },
  { value: 'medium', label: '中' },
  { value: 'high', label: '高' },
];

interface LiveStreamState {
  runId: string;
  reasoning: string;
  text: string;
  tools: ToolCallItem[];
}

export function ChatTabView({ tab }: { tab: WorkbenchTab }) {
  const queryClient = useQueryClient();
  const bindDraftTabToConversation = useWorkbenchStore((s) => s.bindDraftTabToConversation);
  const setConversationRunning = useWorkbenchStore((s) => s.setConversationRunning);

  const conversationId = tab.conversationId;
  const [input, setInput] = useState('');
  const [modelName, setModelName] = useState('gpt-5.2');
  const [effort, setEffort] = useState<ReasoningEffort>('medium');
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [live, setLive] = useState<LiveStreamState | null>(null);
  const [copiedId, setCopiedId] = useState<string | null>(null);

  const unsubscribeRef = useRef<(() => void) | null>(null);
  const bottomRef = useRef<HTMLDivElement | null>(null);

  const convQuery = useQuery({
    queryKey: ['conversation', conversationId],
    queryFn: () => api.getConversation(conversationId!),
    enabled: Boolean(conversationId),
  });

  const messagesQuery = useQuery({
    queryKey: ['messages', conversationId],
    queryFn: () => api.listMessages(conversationId!),
    enabled: Boolean(conversationId),
  });

  const statusQuery = useQuery({
    queryKey: ['context-status', conversationId],
    queryFn: () => api.getContextStatus(conversationId!),
    enabled: Boolean(conversationId),
  });

  useEffect(() => {
    if (convQuery.data) {
      setModelName(convQuery.data.modelName);
      setEffort(convQuery.data.reasoningEffort);
    }
  }, [convQuery.data]);

  const attachRunStream = (convId: string, runId: string) => {
    unsubscribeRef.current?.();
    setConversationRunning(convId, true);
    setLive({ runId, reasoning: '', text: '', tools: [] });

    const unsub = subscribeSse({
      url: `/api/v1/conversations/${convId}/runs/${runId}/stream`,
      autoReconnect: true,
      onFrame: (frame) => {
        try {
          const data = JSON.parse(frame.data) as Record<string, unknown>;
          if (frame.event === 'run.reasoning.delta') {
            const delta = String(data.delta ?? '');
            setLive((cur) => (cur ? { ...cur, reasoning: cur.reasoning + delta } : cur));
          } else if (frame.event === 'run.message.delta') {
            const delta = String(data.delta ?? '');
            setLive((cur) => (cur ? { ...cur, text: cur.text + delta } : cur));
          } else if (frame.event === 'run.tool.started') {
            const tc: ToolCallItem = {
              id: String(data.tool_call_id ?? Math.random()),
              name: String(data.tool_name ?? 'tool'),
              status: 'running',
              argumentsPreview: String(data.arguments_preview ?? ''),
            };
            setLive((cur) => (cur ? { ...cur, tools: [...cur.tools, tc] } : cur));
          } else if (frame.event === 'run.tool.finished') {
            const id = String(data.tool_call_id ?? '');
            setLive((cur) => {
              if (!cur) return cur;
              return {
                ...cur,
                tools: cur.tools.map((t) =>
                  t.id === id
                    ? {
                        ...t,
                        status: data.status === 'failed' ? 'failed' : 'succeeded',
                        durationMs: typeof data.duration_ms === 'number' ? data.duration_ms : undefined,
                        resultPreview: String(data.result_preview ?? ''),
                      }
                    : t,
                ),
              };
            });
          } else if (frame.event === 'run.message.completed') {
            void queryClient.invalidateQueries({ queryKey: ['messages', convId] });
          } else if (frame.event === 'run.completed') {
            setConversationRunning(convId, false);
            setLive(null);
            void queryClient.invalidateQueries({ queryKey: ['messages', convId] });
            void queryClient.invalidateQueries({ queryKey: ['context-status', convId] });
            if (data.status === 'insufficient_credits') {
              setError('账户余额不足，请充值后重试');
            } else if (data.status === 'failed' && data.error && typeof data.error === 'object') {
              setError(String((data.error as { message?: string }).message ?? '运行失败'));
            }
          }
        } catch {
          // ignore malformed frames
        }
      },
      onClose: () => {
        unsubscribeRef.current = null;
      },
    });
    unsubscribeRef.current = unsub;
  };

  // Auto-resume active run if the user refreshes or switches back to a running tab.
  useEffect(() => {
    const activeRunId = statusQuery.data?.activeRunId;
    if (conversationId && activeRunId && live?.runId !== activeRunId) {
      attachRunStream(conversationId, activeRunId);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [conversationId, statusQuery.data?.activeRunId]);

  useEffect(() => {
    return () => {
      unsubscribeRef.current?.();
    };
  }, []);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [messagesQuery.data?.length, live?.text, live?.tools.length]);

  const handleSend = async () => {
    const trimmed = input.trim();
    if (!trimmed || sending) return;
    setError(null);
    setSending(true);
    setInput('');

    try {
      let targetConvId = conversationId;
      if (!targetConvId) {
        const title = trimmed.length > 36 ? `${trimmed.slice(0, 36)}...` : trimmed;
        const created = await api.createConversation({
          title,
          modelName,
          reasoningEffort: effort,
        });
        targetConvId = created.id;
        bindDraftTabToConversation(tab.id, created.id, created.title);
        void queryClient.invalidateQueries({ queryKey: ['conversations'] });
      }

      const res = await api.postMessage(targetConvId, {
        content: trimmed,
        modelName,
        reasoningEffort: effort,
      });

      void queryClient.invalidateQueries({ queryKey: ['messages', targetConvId] });
      if (!res.steering || !live) {
        attachRunStream(targetConvId, res.runId);
      }
    } catch (err) {
      setInput(trimmed);
      setError(err instanceof ApiClientError ? err.message : '发送消息失败');
    } finally {
      setSending(false);
    }
  };

  const handleStop = async () => {
    if (!conversationId || !live) return;
    try {
      await api.cancelRun(conversationId, live.runId);
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : '取消运行失败');
    }
  };

  const handleKeyDown = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      void handleSend();
    }
  };

  const messages = messagesQuery.data ?? [];

  return (
    <div className="flex h-full flex-col bg-[#0b0c0e]">
      {/* Scrollable Message Thread */}
      <div className="min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto max-w-[780px] space-y-6">
          {messages.length === 0 && !live ? (
            <div className="flex flex-col items-center justify-center pt-24 text-center">
              <img
                src={yukiLogo}
                alt="Yuki"
                className="mb-4 h-12 w-12 rounded-2xl shadow-lg shadow-sky-500/20"
              />
              <h2 className="text-base font-medium text-zinc-100">有什么我可以帮你的？</h2>
              <p className="mt-1.5 max-w-md text-xs text-zinc-500">
                支持多轮工具调用、直接读写左侧沙箱工作区文件、随时插话引导与断点续传。
              </p>
            </div>
          ) : (
            messages.map((msg) => (
              <MessageRow
                key={msg.id}
                message={msg}
                copied={copiedId === msg.id}
                onCopy={() => {
                  void navigator.clipboard?.writeText(msg.contentText);
                  setCopiedId(msg.id);
                  setTimeout(() => setCopiedId(null), 1500);
                }}
              />
            ))
          )}

          {/* Live Streaming Assistant Turn */}
          {live && (
            <div className="space-y-2">
              {live.reasoning && (
                <details className="rounded-xl border border-white/[0.07] bg-[#121418] px-3 py-2 text-xs text-zinc-400">
                  <summary className="cursor-pointer select-none text-zinc-400 hover:text-zinc-200">
                    思考过程
                  </summary>
                  <div className="mt-2 whitespace-pre-wrap text-[12px] leading-relaxed text-zinc-400">
                    {live.reasoning}
                  </div>
                </details>
              )}

              {live.tools.map((tc) => (
                <ToolCallCard key={tc.id} item={tc} />
              ))}

              {live.text ? (
                <MarkdownRenderer content={live.text} />
              ) : (
                <div className="inline-flex items-center gap-2 text-xs text-zinc-500">
                  <Sparkles className="h-3.5 w-3.5 animate-pulse text-sky-400" />
                  <span>Yuki 正在思考...</span>
                </div>
              )}
            </div>
          )}

          {error && (
            <div className="rounded-xl border border-rose-500/30 bg-rose-500/10 px-3.5 py-2.5 text-xs text-rose-300">
              {error}
            </div>
          )}

          <div ref={bottomRef} />
        </div>
      </div>

      {/* Floating Bottom Composer */}
      <div className="shrink-0 px-6 pb-5 pt-2">
        <div className="mx-auto max-w-[780px] rounded-2xl border border-white/[0.09] bg-[#14161a] px-4 py-3 shadow-xl shadow-black/40 focus-within:border-sky-400/40">
          <textarea
            rows={2}
            value={input}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={handleKeyDown}
            placeholder={live ? '运行中可随时输入补充指令（插话引导）...' : '问点什么'}
            className="max-h-40 w-full resize-none bg-transparent text-sm text-zinc-100 placeholder-zinc-500 outline-none"
          />

          <div className="mt-2 flex items-center justify-between">
            <div className="flex items-center gap-1.5">
              <button
                type="button"
                title="工作区文件可在左侧文件树上传"
                className="flex h-7 w-7 items-center justify-center rounded-lg text-zinc-400 transition hover:bg-white/[0.06] hover:text-zinc-200"
              >
                <Paperclip className="h-4 w-4" />
              </button>
              {statusQuery.data && statusQuery.data.estimatedTokens > 0 && (
                <span className="text-[11px] text-zinc-500">
                  Epoch {statusQuery.data.currentEpoch} · {Math.round(statusQuery.data.usageRatio * 100)}%
                </span>
              )}
            </div>

            <div className="flex items-center gap-2">
              <div className="relative flex items-center">
                <select
                  aria-label="选择模型"
                  value={modelName}
                  onChange={(e) => setModelName(e.target.value)}
                  className="appearance-none rounded-lg bg-transparent py-1 pl-2 pr-6 text-xs text-zinc-300 outline-none transition hover:bg-white/[0.05]"
                >
                  {MODELS.map((m) => (
                    <option key={m} value={m} className="bg-[#16181c] text-zinc-100">
                      {m}
                    </option>
                  ))}
                </select>
                <ChevronDown className="pointer-events-none -ml-4 h-3 w-3 text-zinc-500" />
              </div>

              <span className="text-zinc-700">·</span>

              <div className="relative flex items-center">
                <select
                  aria-label="推理强度"
                  value={effort}
                  onChange={(e) => setEffort(e.target.value as ReasoningEffort)}
                  className="appearance-none rounded-lg bg-transparent py-1 pl-1.5 pr-5 text-xs text-zinc-300 outline-none transition hover:bg-white/[0.05]"
                >
                  {EFFORTS.map((ef) => (
                    <option key={ef.value} value={ef.value} className="bg-[#16181c] text-zinc-100">
                      {ef.label}
                    </option>
                  ))}
                </select>
                <ChevronDown className="pointer-events-none -ml-4 h-3 w-3 text-zinc-500" />
              </div>

              {live && !input.trim() ? (
                <button
                  type="button"
                  title="停止生成"
                  onClick={() => void handleStop()}
                  className="flex h-8 w-8 items-center justify-center rounded-full bg-zinc-200 text-slate-950 transition hover:bg-white"
                >
                  <Square className="h-3.5 w-3.5 fill-current" />
                </button>
              ) : (
                <button
                  type="button"
                  title={live ? '插话发送' : '发送'}
                  disabled={!input.trim() || sending}
                  onClick={() => void handleSend()}
                  className="flex h-8 w-8 items-center justify-center rounded-full bg-sky-500 text-slate-950 transition hover:bg-sky-400 disabled:bg-zinc-700 disabled:text-zinc-500"
                >
                  <ArrowUp className="h-4 w-4" />
                </button>
              )}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}

function MessageRow({
  message,
  copied,
  onCopy,
}: {
  message: Message;
  copied: boolean;
  onCopy: () => void;
}) {
  const isUser = message.role.toLowerCase() === 'user';
  if (isUser) {
    return (
      <div className="flex justify-end">
        <div className="max-w-[78%] rounded-2xl bg-sky-500 px-4 py-2.5 text-sm leading-relaxed text-slate-950 font-medium shadow-md shadow-sky-500/15">
          {message.contentText}
        </div>
      </div>
    );
  }

  const parts = parseMessageParts(message.partsJson);
  const toolParts = parts.filter((p) => p.type === 'tool_call');
  const reasoningParts = parts.filter((p) => p.type === 'reasoning' && p.summary);

  return (
    <div className="group space-y-2">
      {reasoningParts.map((rp, i) => (
        <details
          key={`r-${i}`}
          className="rounded-xl border border-white/[0.07] bg-[#121418] px-3 py-2 text-xs text-zinc-400"
        >
          <summary className="cursor-pointer select-none hover:text-zinc-200">思考过程</summary>
          <div className="mt-2 whitespace-pre-wrap text-[12px] leading-relaxed">{rp.summary}</div>
        </details>
      ))}

      {toolParts.map((tp, idx) => (
        <ToolCallCard
          key={tp.tool_call_id ?? `tc-${idx}`}
          item={{
            id: tp.tool_call_id ?? `tc-${idx}`,
            name: tp.tool_name ?? 'tool',
            status: tp.status === 'failed' ? 'failed' : 'succeeded',
            durationMs: tp.duration_ms,
            argumentsPreview: tp.arguments_preview,
            resultPreview: tp.result_preview,
          }}
        />
      ))}

      {message.contentText && <MarkdownRenderer content={message.contentText} />}

      {message.contentText && (
        <div className="flex items-center gap-1 pt-0.5 opacity-60 transition group-hover:opacity-100">
          <button
            type="button"
            onClick={onCopy}
            title="复制回复"
            className="flex h-7 w-7 items-center justify-center rounded-md text-zinc-400 transition hover:bg-white/[0.06] hover:text-sky-300"
          >
            {copied ? <Check className="h-3.5 w-3.5 text-sky-400" /> : <Copy className="h-3.5 w-3.5" />}
          </button>
        </div>
      )}
    </div>
  );
}
