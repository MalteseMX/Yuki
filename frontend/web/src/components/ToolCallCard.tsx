import { useState } from 'react';
import { CheckCircle2, ChevronDown, ChevronRight, Loader2, XCircle } from 'lucide-react';

export interface ToolCallItem {
  id: string;
  name: string;
  status: 'running' | 'succeeded' | 'failed';
  durationMs?: number;
  argumentsPreview?: string;
  resultPreview?: string;
}

export function ToolCallCard({ item }: { item: ToolCallItem }) {
  const [expanded, setExpanded] = useState(false);

  return (
    <div className="my-1.5">
      <button
        type="button"
        onClick={() => setExpanded((e) => !e)}
        className="inline-flex items-center gap-1.5 text-xs text-zinc-400 transition hover:text-zinc-200"
      >
        {item.status === 'running' ? (
          <Loader2 className="h-3.5 w-3.5 animate-spin text-sky-400" />
        ) : item.status === 'failed' ? (
          <XCircle className="h-3.5 w-3.5 text-rose-400" />
        ) : (
          <CheckCircle2 className="h-3.5 w-3.5 text-sky-400/80" />
        )}
        <span>
          调用工具 <span className="font-mono text-zinc-300">{item.name}</span>
        </span>
        {item.durationMs !== undefined && item.status !== 'running' && (
          <span className="text-[11px] text-zinc-500">{item.durationMs}ms</span>
        )}
        {expanded ? (
          <ChevronDown className="h-3.5 w-3.5 text-zinc-500" />
        ) : (
          <ChevronRight className="h-3.5 w-3.5 text-zinc-500" />
        )}
      </button>

      {expanded && (
        <div className="mt-1.5 space-y-2 rounded-xl border border-white/[0.08] bg-[#131519] p-3 text-xs">
          {item.argumentsPreview && (
            <div>
              <div className="mb-1 text-[11px] text-zinc-500">参数</div>
              <pre className="overflow-x-auto whitespace-pre-wrap break-all rounded-lg bg-[#0d0f12] p-2 font-mono text-[11px] text-zinc-300">
                {item.argumentsPreview}
              </pre>
            </div>
          )}
          {item.resultPreview && (
            <div>
              <div className="mb-1 text-[11px] text-zinc-500">返回</div>
              <pre className="overflow-x-auto whitespace-pre-wrap break-all rounded-lg bg-[#0d0f12] p-2 font-mono text-[11px] text-sky-200/90">
                {item.resultPreview}
              </pre>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
