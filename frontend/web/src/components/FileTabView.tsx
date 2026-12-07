import { useEffect, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Check,
  Code2,
  Download,
  Eye,
  RefreshCw,
  Save,
  Table2,
} from 'lucide-react';
import { api, ApiClientError } from '@/lib/api';
import { parseCsv } from '@/lib/csv';
import { MarkdownRenderer } from '@/components/MarkdownRenderer';
import { useWorkbenchStore, type WorkbenchTab } from '@/store/workbenchStore';

export function FileTabView({ tab }: { tab: WorkbenchTab }) {
  const queryClient = useQueryClient();
  const { setTabDirty, workspaceRevision, lastChangedPaths } = useWorkbenchStore();

  const filePath = tab.filePath!;
  const lower = filePath.toLowerCase();
  const isMarkdown = lower.endsWith('.md') || lower.endsWith('.markdown');
  const isCsv = lower.endsWith('.csv');

  const [viewMode, setViewMode] = useState<'preview' | 'edit'>(isMarkdown || isCsv ? 'preview' : 'edit');
  const [draft, setDraft] = useState('');
  const [etag, setEtag] = useState<string>('');
  const [dirty, setDirty] = useState(false);
  const [savedNotice, setSavedNotice] = useState(false);
  const [externalUpdated, setExternalUpdated] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const fileQuery = useQuery({
    queryKey: ['workspace', 'file', filePath],
    queryFn: () => api.workspaceReadFile(filePath),
  });

  useEffect(() => {
    if (!fileQuery.data) return;
    if (!dirty) {
      setDraft(fileQuery.data.content);
      setEtag(fileQuery.data.etag);
      setExternalUpdated(false);
    }
  }, [fileQuery.data, dirty]);

  // Hot-refresh when Agent or another tab updates this file over SSE.
  useEffect(() => {
    if (workspaceRevision === 0) return;
    if (!lastChangedPaths.includes(filePath)) return;
    if (dirty) {
      setExternalUpdated(true);
    } else {
      void fileQuery.refetch();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [workspaceRevision]);

  const saveMut = useMutation({
    mutationFn: () => api.workspaceWriteFile(filePath, draft, etag || undefined),
    onSuccess: (updated) => {
      setEtag(updated.etag);
      setDirty(false);
      setTabDirty(tab.id, false);
      setExternalUpdated(false);
      setError(null);
      setSavedNotice(true);
      setTimeout(() => setSavedNotice(false), 1500);
      void queryClient.invalidateQueries({ queryKey: ['workspace', 'file', filePath] });
    },
    onError: (err) => {
      if (err instanceof ApiClientError && err.status === 409) {
        setError('文件已被其他会话或 Agent 更新（ETag 冲突），请先刷新获取最新版本。');
        setExternalUpdated(true);
      } else {
        setError(err instanceof ApiClientError ? err.message : '保存失败');
      }
    },
  });

  // Cmd/Ctrl + S shortcut
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 's') {
        e.preventDefault();
        if (dirty && !saveMut.isPending) {
          saveMut.mutate();
        }
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [dirty, saveMut]);

  const csvRows = useMemo(() => (isCsv ? parseCsv(draft) : []), [isCsv, draft]);

  if (fileQuery.isLoading) {
    return (
      <div className="flex h-full items-center justify-center text-xs text-zinc-500">
        正在读取 {filePath}...
      </div>
    );
  }

  if (fileQuery.isError) {
    return (
      <div className="flex h-full flex-col items-center justify-center gap-2 text-xs text-rose-300">
        <span>无法读取文件：{filePath}</span>
        <button
          type="button"
          onClick={() => void fileQuery.refetch()}
          className="rounded-lg bg-white/[0.06] px-3 py-1.5 text-zinc-200 hover:bg-white/[0.1]"
        >
          重试
        </button>
      </div>
    );
  }

  const file = fileQuery.data!;

  return (
    <div className="flex h-full flex-col bg-[#0b0c0e]">
      {/* File Toolbar */}
      <div className="flex h-10 shrink-0 items-center justify-between border-b border-white/[0.07] bg-[#0e1014] px-4">
        <div className="flex min-w-0 items-center gap-2 text-xs">
          <span className="truncate font-mono text-zinc-300">{file.path}</span>
          <span className="rounded bg-white/[0.05] px-1.5 py-0.5 font-mono text-[10px] text-zinc-500">
            v{file.version}
          </span>
        </div>

        <div className="flex items-center gap-1.5">
          {(isMarkdown || isCsv) && (
            <div className="flex rounded-lg border border-white/[0.08] bg-[#14161a] p-0.5 text-[11px]">
              <button
                type="button"
                onClick={() => setViewMode('preview')}
                className={`flex items-center gap-1 rounded-md px-2 py-1 transition ${
                  viewMode === 'preview' ? 'bg-sky-500/20 text-sky-300' : 'text-zinc-400 hover:text-zinc-200'
                }`}
              >
                {isCsv ? <Table2 className="h-3 w-3" /> : <Eye className="h-3 w-3" />}
                {isCsv ? '表格' : '预览'}
              </button>
              <button
                type="button"
                onClick={() => setViewMode('edit')}
                className={`flex items-center gap-1 rounded-md px-2 py-1 transition ${
                  viewMode === 'edit' ? 'bg-sky-500/20 text-sky-300' : 'text-zinc-400 hover:text-zinc-200'
                }`}
              >
                <Code2 className="h-3 w-3" />
                源码
              </button>
            </div>
          )}

          {file.isText && (
            <button
              type="button"
              disabled={!dirty || saveMut.isPending}
              onClick={() => saveMut.mutate()}
              className="flex items-center gap-1.5 rounded-lg bg-sky-500 px-2.5 py-1 text-xs font-medium text-slate-950 transition hover:bg-sky-400 disabled:bg-white/[0.06] disabled:text-zinc-500"
            >
              {savedNotice ? <Check className="h-3.5 w-3.5" /> : <Save className="h-3.5 w-3.5" />}
              {savedNotice ? '已保存' : '保存'}
            </button>
          )}

          <a
            href={api.workspaceDownloadUrl(file.path)}
            title="下载原文件"
            className="flex h-7 w-7 items-center justify-center rounded-lg text-zinc-400 transition hover:bg-white/[0.06] hover:text-zinc-100"
          >
            <Download className="h-3.5 w-3.5" />
          </a>
        </div>
      </div>

      {externalUpdated && (
        <div className="flex items-center justify-between border-b border-sky-400/20 bg-sky-500/10 px-4 py-1.5 text-xs text-sky-200">
          <span>该文件已在后台更新。</span>
          <button
            type="button"
            onClick={() => {
              setDirty(false);
              setTabDirty(tab.id, false);
              setError(null);
              void fileQuery.refetch();
            }}
            className="inline-flex items-center gap-1 rounded-md bg-sky-500/20 px-2 py-0.5 text-[11px] font-medium text-sky-200 hover:bg-sky-500/30"
          >
            <RefreshCw className="h-3 w-3" />
            拉取最新版
          </button>
        </div>
      )}

      {error && (
        <div className="border-b border-rose-500/25 bg-rose-500/10 px-4 py-2 text-xs text-rose-300">
          {error}
        </div>
      )}

      {/* Body */}
      <div className="min-h-0 flex-1 overflow-auto">
        {!file.isText ? (
          <div className="flex h-full flex-col items-center justify-center gap-3 text-xs text-zinc-400">
            <span>二进制文件（{file.mimeType} · {file.sizeBytes} bytes）</span>
            <a
              href={api.workspaceDownloadUrl(file.path)}
              className="rounded-lg bg-sky-500 px-3.5 py-1.5 font-medium text-slate-950 hover:bg-sky-400"
            >
              下载查看
            </a>
          </div>
        ) : viewMode === 'preview' && isMarkdown ? (
          <div className="mx-auto max-w-[780px] px-8 py-7">
            <MarkdownRenderer content={draft || '*空 Markdown 文件*'} />
          </div>
        ) : viewMode === 'preview' && isCsv ? (
          <div className="p-6">
            {csvRows.length === 0 ? (
              <div className="text-xs text-zinc-500">空 CSV 文件</div>
            ) : (
              <div className="overflow-x-auto rounded-xl border border-white/[0.09] bg-[#131519]">
                <table className="w-full border-collapse text-left text-xs">
                  <thead>
                    <tr className="border-b border-white/[0.08] bg-[#16191f] text-zinc-400">
                      {csvRows[0].map((header, idx) => (
                        <th key={idx} className="px-4 py-2.5 font-medium">
                          {header}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {csvRows.slice(1).map((row, rIdx) => (
                      <tr key={rIdx} className="border-b border-white/[0.05] last:border-none hover:bg-white/[0.02]">
                        {csvRows[0].map((_, cIdx) => (
                          <td key={cIdx} className="px-4 py-2 text-zinc-200">
                            {row[cIdx] ?? ''}
                          </td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        ) : (
          <textarea
            value={draft}
            onChange={(e) => {
              setDraft(e.target.value);
              if (!dirty) {
                setDirty(true);
                setTabDirty(tab.id, true);
              }
            }}
            spellCheck={false}
            className="h-full w-full resize-none bg-[#0b0c0e] p-6 font-mono text-[13px] leading-relaxed text-zinc-200 outline-none"
          />
        )}
      </div>
    </div>
  );
}
