import { useState } from 'react';
import { CheckCircle2, ChevronDown, ChevronRight, FileText, Loader2, XCircle } from 'lucide-react';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import { useWorkbenchStore } from '@/store/workbenchStore';

export interface ToolCallItem {
  id: string;
  name: string;
  status: 'running' | 'succeeded' | 'failed';
  durationMs?: number;
  argumentsPreview?: string;
  resultPreview?: string;
}

function tryExtractWorkspacePath(item: ToolCallItem): string | null {
  if (!item.name.startsWith('workspace_') || !item.argumentsPreview) return null;
  try {
    const parsed = JSON.parse(item.argumentsPreview) as { path?: unknown };
    return typeof parsed.path === 'string' && parsed.path.trim() ? parsed.path.trim() : null;
  } catch {
    return null;
  }
}

export function ToolCallCard({ item }: { item: ToolCallItem }) {
  const [open, setOpen] = useState(false);
  const openWorkspaceFile = useWorkbenchStore((s) => s.openWorkspaceFile);
  const linkedPath = tryExtractWorkspacePath(item);

  return (
    <Collapsible open={open} onOpenChange={setOpen} className="my-1.5">
      <div className="flex flex-wrap items-center gap-2">
        <CollapsibleTrigger asChild>
          <button
            type="button"
            className="inline-flex items-center gap-1.5 rounded-full border border-border bg-muted/60 px-2.5 py-1 text-xs text-muted-foreground transition hover:bg-muted hover:text-foreground"
          >
            {item.status === 'running' ? (
              <Loader2 className="h-3.5 w-3.5 animate-spin text-primary" />
            ) : item.status === 'failed' ? (
              <XCircle className="h-3.5 w-3.5 text-destructive" />
            ) : (
              <CheckCircle2 className="h-3.5 w-3.5 text-primary" />
            )}
            <span>
              调用工具 <span className="font-mono text-foreground">{item.name}</span>
            </span>
            {item.durationMs !== undefined && item.status !== 'running' && (
              <span className="text-[11px] opacity-75">{item.durationMs}ms</span>
            )}
            {open ? <ChevronDown className="h-3 w-3" /> : <ChevronRight className="h-3 w-3" />}
          </button>
        </CollapsibleTrigger>

        {linkedPath && item.status === 'succeeded' && item.name !== 'workspace_delete' && (
          <button
            type="button"
            onClick={() => openWorkspaceFile(linkedPath)}
            className="inline-flex items-center gap-1 rounded-full border border-primary/25 bg-primary/8 px-2.5 py-1 text-xs font-medium text-primary transition hover:bg-primary/15"
          >
            <FileText className="h-3 w-3" />
            <span className="font-mono">{linkedPath}</span>
          </button>
        )}
      </div>

      <CollapsibleContent className="mt-2 space-y-2 rounded-xl border border-border bg-muted/40 p-3 text-xs">
        {item.argumentsPreview && (
          <div>
            <div className="mb-1 text-[11px] font-medium text-muted-foreground">参数</div>
            <pre className="overflow-x-auto whitespace-pre-wrap break-all rounded-lg border border-border bg-background p-2 font-mono text-[11px] text-foreground">
              {item.argumentsPreview}
            </pre>
          </div>
        )}
        {item.resultPreview && (
          <div>
            <div className="mb-1 text-[11px] font-medium text-muted-foreground">结果</div>
            <pre className="overflow-x-auto whitespace-pre-wrap break-all rounded-lg border border-border bg-background p-2 font-mono text-[11px] text-foreground">
              {item.resultPreview}
            </pre>
          </div>
        )}
      </CollapsibleContent>
    </Collapsible>
  );
}
