import { useEffect, useRef, useState, type KeyboardEvent } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowUp,
  Check,
  ChevronDown,
  Copy,
  FolderOpen,
  Moon,
  PanelLeftOpen,
  Plus,
  Sparkles,
  Square,
  SquarePen,
  Sun,
} from 'lucide-react';
import { MarkdownRenderer } from '@/components/MarkdownRenderer';
import { ToolCallCard, type ToolCallItem } from '@/components/ToolCallCard';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import {
  DropdownMenu,
  DropdownMenuCheckboxItem,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { api, ApiClientError } from '@/lib/api';
import { subscribeSse } from '@/lib/sse';
import { parseMessageParts, type Message, type ReasoningEffort } from '@/lib/types';
import { cn } from '@/lib/utils';
import { useAuthStore } from '@/store/authStore';
import { useThemeStore } from '@/store/themeStore';
import { useWorkbenchStore } from '@/store/workbenchStore';

const MODELS = ['gpt-5.2', 'gpt-5-mini', 'deepseek-v4.1-flash', 'claude-sonnet-4'];
const EFFORTS: Array<{ value: ReasoningEffort; label: string }> = [
  { value: 'low', label: '低推理' },
  { value: 'medium', label: '标准推理' },
  { value: 'high', label: '深度推理' },
];

const QUICK_PROMPTS = [
  '你都有哪些功能？',
  '帮我制定本周计划并写入 weekly-plan.md',
  '查看我的工作区文件并总结要点',
];

interface LiveStreamState {
  runId: string;
  reasoning: string;
  text: string;
  tools: ToolCallItem[];
}

export function ChatCanvas() {
  const queryClient = useQueryClient();
  const user = useAuthStore((s) => s.user);
  const { theme, toggleTheme } = useThemeStore();

  const {
    sidebarOpen,
    activeConversationId,
    workspaceOpen,
    setSidebarOpen,
    startNewChat,
    selectConversation,
    toggleWorkspace,
    openAuthDialog,
    setConversationRunning,
  } = useWorkbenchStore();

  const [input, setInput] = useState('');
  const [modelName, setModelName] = useState('gpt-5.2');
  const [effort, setEffort] = useState<ReasoningEffort>('medium');
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [live, setLive] = useState<LiveStreamState | null>(null);
  const [copiedId, setCopiedId] = useState<string | null>(null);

  const unsubscribeRef = useRef<(() => void) | null>(null);
  const bottomRef = useRef<HTMLDivElement | null>(null);
  const textareaRef = useRef<HTMLTextAreaElement | null>(null);

  const convQuery = useQuery({
    queryKey: ['conversation', activeConversationId],
    queryFn: () => api.getConversation(activeConversationId!),
    enabled: Boolean(user && activeConversationId),
  });

  const messagesQuery = useQuery({
    queryKey: ['messages', activeConversationId],
    queryFn: () => api.listMessages(activeConversationId!),
    enabled: Boolean(user && activeConversationId),
  });

  const statusQuery = useQuery({
    queryKey: ['context-status', activeConversationId],
    queryFn: () => api.getContextStatus(activeConversationId!),
    enabled: Boolean(user && activeConversationId),
  });

  useEffect(() => {
    if (convQuery.data) {
      setModelName(convQuery.data.modelName);
      setEffort(convQuery.data.reasoningEffort);
    }
  }, [convQuery.data]);

  // Reset live stream when switching conversations.
  useEffect(() => {
    unsubscribeRef.current?.();
    unsubscribeRef.current = null;
    setLive(null);
    setError(null);
  }, [activeConversationId]);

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
            setLive((cur) =>
              cur
                ? {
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
                  }
                : cur,
            );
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

  useEffect(() => {
    const activeRunId = statusQuery.data?.activeRunId;
    if (activeConversationId && activeRunId && live?.runId !== activeRunId) {
      attachRunStream(activeConversationId, activeRunId);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeConversationId, statusQuery.data?.activeRunId]);

  useEffect(() => () => unsubscribeRef.current?.(), []);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [messagesQuery.data?.length, live?.text, live?.tools.length]);

  const handleSend = async (overrideText?: string) => {
    const trimmed = (overrideText ?? input).trim();
    if (!trimmed || sending) return;

    if (!user) {
      openAuthDialog('login');
      return;
    }

    setError(null);
    setSending(true);
    setInput('');

    try {
      let targetConvId = activeConversationId;
      if (!targetConvId) {
        const title = trimmed.length > 36 ? `${trimmed.slice(0, 36)}...` : trimmed;
        const created = await api.createConversation({
          title,
          modelName,
          reasoningEffort: effort,
        });
        targetConvId = created.id;
        selectConversation(created.id);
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
    if (!activeConversationId || !live) return;
    try {
      await api.cancelRun(activeConversationId, live.runId);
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
  const isEmptyState = !activeConversationId || (messages.length === 0 && !live);

  const composer = (
    <div className="w-full max-w-[680px]">
      <div className="flex items-end gap-2 rounded-[28px] border border-border bg-card px-3 py-2.5 shadow-[0_2px_18px_rgba(0,0,0,0.06)] transition focus-within:border-primary/50 focus-within:shadow-[0_4px_24px_rgba(14,165,233,0.12)] dark:shadow-[0_2px_18px_rgba(0,0,0,0.35)]">
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <Button
              variant="ghost"
              size="icon"
              title="更多操作"
              className="mb-0.5 h-8 w-8 shrink-0 rounded-full text-muted-foreground hover:text-foreground"
            >
              <Plus className="h-[18px] w-[18px]" />
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="start" className="w-48">
            <DropdownMenuItem
              onClick={() => {
                if (!user) openAuthDialog('login');
                else toggleWorkspace();
              }}
            >
              <FolderOpen className="h-3.5 w-3.5 text-primary" />
              <span>打开工作区文件</span>
            </DropdownMenuItem>
            <DropdownMenuSeparator />
            <DropdownMenuLabel>推理强度</DropdownMenuLabel>
            {EFFORTS.map((ef) => (
              <DropdownMenuCheckboxItem
                key={ef.value}
                checked={effort === ef.value}
                onCheckedChange={() => setEffort(ef.value)}
              >
                {ef.label}
              </DropdownMenuCheckboxItem>
            ))}
          </DropdownMenuContent>
        </DropdownMenu>

        <textarea
          ref={textareaRef}
          rows={1}
          value={input}
          onChange={(e) => {
            setInput(e.target.value);
            e.target.style.height = 'auto';
            e.target.style.height = `${Math.min(180, e.target.scrollHeight)}px`;
          }}
          onKeyDown={handleKeyDown}
          placeholder={live ? '运行中可随时输入补充指令（插话）...' : '询问 Yuki'}
          className="max-h-[180px] min-h-[36px] flex-1 resize-none bg-transparent py-1.5 text-[15px] leading-6 text-foreground placeholder:text-muted-foreground focus:outline-none"
        />

        {live && !input.trim() ? (
          <Button
            size="icon"
            variant="dark"
            title="停止生成"
            onClick={() => void handleStop()}
            className="mb-0.5 h-8 w-8 shrink-0 rounded-full"
          >
            <Square className="h-3.5 w-3.5 fill-current" />
          </Button>
        ) : (
          <Button
            size="icon"
            title={live ? '插话发送' : '发送'}
            disabled={!input.trim() || sending}
            onClick={() => void handleSend()}
            className="mb-0.5 h-8 w-8 shrink-0 rounded-full bg-primary text-primary-foreground shadow-xs hover:bg-primary/90 disabled:bg-muted disabled:text-muted-foreground"
          >
            <ArrowUp className="h-4 w-4" />
          </Button>
        )}
      </div>
    </div>
  );

  return (
    <div className="flex h-full min-w-0 flex-1 flex-col bg-background">
      {/* Ultra-clean ChatGPT Top Bar */}
      <header className="flex h-14 shrink-0 items-center justify-between px-4">
        <div className="flex items-center gap-1.5">
          {!sidebarOpen && (
            <>
              <Button
                variant="ghost"
                size="icon"
                title="展开侧边栏"
                onClick={() => setSidebarOpen(true)}
                className="text-muted-foreground hover:text-foreground"
              >
                <PanelLeftOpen className="h-[18px] w-[18px]" />
              </Button>
              <Button
                variant="ghost"
                size="icon"
                title="新聊天"
                onClick={startNewChat}
                className="text-muted-foreground hover:text-foreground"
              >
                <SquarePen className="h-[17px] w-[17px]" />
              </Button>
            </>
          )}

          {/* Model & Reasoning Dropdown */}
          <DropdownMenu>
            <DropdownMenuTrigger asChild>
              <button
                type="button"
                className="inline-flex items-center gap-1.5 rounded-lg px-2.5 py-1.5 text-sm font-medium text-foreground transition hover:bg-accent"
              >
                <span>{modelName}</span>
                <ChevronDown className="h-3.5 w-3.5 text-muted-foreground" />
              </button>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="start" className="w-52">
              <DropdownMenuLabel>模型</DropdownMenuLabel>
              {MODELS.map((m) => (
                <DropdownMenuCheckboxItem
                  key={m}
                  checked={modelName === m}
                  onCheckedChange={() => setModelName(m)}
                >
                  {m}
                </DropdownMenuCheckboxItem>
              ))}
              <DropdownMenuSeparator />
              <DropdownMenuLabel>推理强度</DropdownMenuLabel>
              {EFFORTS.map((ef) => (
                <DropdownMenuCheckboxItem
                  key={ef.value}
                  checked={effort === ef.value}
                  onCheckedChange={() => setEffort(ef.value)}
                >
                  {ef.label}
                </DropdownMenuCheckboxItem>
              ))}
            </DropdownMenuContent>
          </DropdownMenu>

          {statusQuery.data && statusQuery.data.estimatedTokens > 0 && (
            <Badge variant="outline" className="hidden font-mono text-[10px] sm:inline-flex">
              Epoch {statusQuery.data.currentEpoch} · {Math.round(statusQuery.data.usageRatio * 100)}%
            </Badge>
          )}
        </div>

        {/* Top Right Actions (Auth pills for guest; Workspace toggle + theme toggle) */}
        <div className="flex items-center gap-2">
          <Button
            variant="ghost"
            size="icon"
            title={theme === 'light' ? '切换深色模式' : '切换浅色模式'}
            onClick={toggleTheme}
            className="rounded-full text-muted-foreground hover:text-foreground"
          >
            {theme === 'light' ? <Moon className="h-4 w-4" /> : <Sun className="h-4 w-4" />}
          </Button>

          {user ? (
            <Button
              variant={workspaceOpen ? 'default' : 'outline'}
              size="pill"
              onClick={toggleWorkspace}
              className={cn('h-8 gap-1.5 px-3.5 text-xs', workspaceOpen && 'shadow-xs')}
            >
              <FolderOpen className="h-3.5 w-3.5" />
              <span>工作区</span>
            </Button>
          ) : (
            <>
              <Button
                variant="dark"
                size="pill"
                className="h-9 px-4 text-[13px]"
                onClick={() => openAuthDialog('login')}
              >
                登录
              </Button>
              <Button
                variant="outline"
                size="pill"
                className="h-9 px-4 text-[13px]"
                onClick={() => openAuthDialog('register')}
              >
                免费注册
              </Button>
            </>
          )}
        </div>
      </header>

      {/* Main Body: Centered Hero Empty State OR Scrollable Thread */}
      {isEmptyState ? (
        <div className="flex min-h-0 flex-1 flex-col items-center justify-center px-4 pb-16">
          <h1 className="mb-7 text-center text-[28px] font-semibold tracking-tight text-foreground">
            我们先从哪里开始呢？
          </h1>

          {composer}

          <div className="mt-4 flex flex-wrap items-center justify-center gap-2">
            {QUICK_PROMPTS.map((prompt) => (
              <button
                key={prompt}
                type="button"
                onClick={() => void handleSend(prompt)}
                className="rounded-full border border-border bg-background px-4 py-2 text-[13px] text-foreground/85 shadow-2xs transition hover:border-primary/40 hover:bg-accent"
              >
                {prompt}
              </button>
            ))}
          </div>

          {error && (
            <div className="mt-4 max-w-md rounded-xl border border-destructive/30 bg-destructive/10 px-4 py-2 text-xs text-destructive">
              {error}
            </div>
          )}
        </div>
      ) : (
        <>
          <div className="min-h-0 flex-1 overflow-y-auto px-4 py-6">
            <div className="mx-auto max-w-[740px] space-y-6">
              {messages.map((msg) => (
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
              ))}

              {live && (
                <div className="space-y-2.5">
                  {live.reasoning && (
                    <Collapsible>
                      <CollapsibleTrigger asChild>
                        <button
                          type="button"
                          className="inline-flex items-center gap-1.5 text-xs text-muted-foreground hover:text-foreground"
                        >
                          <Sparkles className="h-3.5 w-3.5 text-primary" />
                          <span>思考过程</span>
                        </button>
                      </CollapsibleTrigger>
                      <CollapsibleContent className="mt-2 rounded-xl border border-border bg-muted/50 p-3 text-xs leading-relaxed text-muted-foreground whitespace-pre-wrap">
                        {live.reasoning}
                      </CollapsibleContent>
                    </Collapsible>
                  )}

                  {live.tools.map((tc) => (
                    <ToolCallCard key={tc.id} item={tc} />
                  ))}

                  {live.text ? (
                    <MarkdownRenderer content={live.text} />
                  ) : (
                    <div className="inline-flex items-center gap-2 text-xs text-muted-foreground">
                      <Sparkles className="h-3.5 w-3.5 animate-pulse text-primary" />
                      <span>Yuki 正在思考...</span>
                    </div>
                  )}
                </div>
              )}

              {error && (
                <div className="rounded-xl border border-destructive/30 bg-destructive/10 px-4 py-2.5 text-xs text-destructive">
                  {error}
                </div>
              )}

              <div ref={bottomRef} />
            </div>
          </div>

          <div className="flex shrink-0 flex-col items-center px-4 pb-3 pt-2">
            {composer}
          </div>
        </>
      )}

      {/* Subtle Footer Disclaimer */}
      <footer className="shrink-0 pb-2.5 pt-1 text-center text-[11px] text-muted-foreground">
        Yuki 是 AI 工作台助手，生成内容请核对重要信息。
      </footer>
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
        <div className="max-w-[78%] rounded-3xl border border-primary/20 bg-primary/10 px-4 py-2.5 text-[15px] leading-relaxed text-foreground">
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
      {reasoningParts.map((rp, idx) => (
        <Collapsible key={`r-${idx}`}>
          <CollapsibleTrigger asChild>
            <button
              type="button"
              className="inline-flex items-center gap-1.5 text-xs text-muted-foreground hover:text-foreground"
            >
              <Sparkles className="h-3.5 w-3.5 text-primary" />
              <span>已思考</span>
            </button>
          </CollapsibleTrigger>
          <CollapsibleContent className="mt-1.5 rounded-xl border border-border bg-muted/50 p-3 text-xs leading-relaxed text-muted-foreground whitespace-pre-wrap">
            {rp.summary}
          </CollapsibleContent>
        </Collapsible>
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
          <Button
            variant="ghost"
            size="icon-sm"
            onClick={onCopy}
            title="复制回复"
            className="text-muted-foreground hover:text-foreground"
          >
            {copied ? <Check className="h-3.5 w-3.5 text-primary" /> : <Copy className="h-3.5 w-3.5" />}
          </Button>
        </div>
      )}
    </div>
  );
}
