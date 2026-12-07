import { useEffect, useMemo, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Check,
  ChevronDown,
  ChevronRight,
  Code2,
  Download,
  Eye,
  FileCode2,
  FilePlus,
  FileSpreadsheet,
  FileText,
  FolderPlus,
  Info,
  Pencil,
  RefreshCw,
  Save,
  Table2,
  Trash2,
  Upload,
  X,
} from 'lucide-react';
import { MarkdownRenderer } from '@/components/MarkdownRenderer';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import {
  ContextMenu,
  ContextMenuContent,
  ContextMenuItem,
  ContextMenuSeparator,
  ContextMenuTrigger,
} from '@/components/ui/context-menu';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { api, ApiClientError } from '@/lib/api';
import { parseCsv } from '@/lib/csv';
import { isDirectoryNode, type WorkspaceTreeNode } from '@/lib/types';
import { cn } from '@/lib/utils';
import { useWorkbenchStore } from '@/store/workbenchStore';

export function WorkspaceCanvas() {
  const queryClient = useQueryClient();
  const {
    workspaceOpen,
    workspaceWidth,
    activeFilePath,
    workspaceRevision,
    lastChangedPaths,
    setWorkspaceOpen,
    setWorkspaceWidth,
    openWorkspaceFile,
  } = useWorkbenchStore();

  const [expanded, setExpanded] = useState<Record<string, boolean>>({});
  const [lazyChildren, setLazyChildren] = useState<Record<string, WorkspaceTreeNode[]>>({});
  const [treeError, setTreeError] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const draggingRef = useRef(false);

  const treeQuery = useQuery({
    queryKey: ['workspace', 'tree', ''],
    queryFn: () => api.workspaceTree('', 2),
    enabled: workspaceOpen,
  });

  // Refresh expanded nested directories when SSE signals workspace.tree.changed.
  useEffect(() => {
    if (!workspaceOpen || workspaceRevision === 0) return;
    const dirs = Object.keys(expanded).filter((k) => expanded[k]);
    if (dirs.length === 0) return;
    void Promise.all(
      dirs.map(async (dir) => {
        try {
          const kids = await api.workspaceTree(dir, 1);
          setLazyChildren((prev) => ({ ...prev, [dir]: kids }));
        } catch {
          // ignore deleted directories
        }
      }),
    );
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [workspaceRevision, workspaceOpen]);

  // Drag resize handle
  useEffect(() => {
    const onMove = (e: MouseEvent) => {
      if (!draggingRef.current) return;
      setWorkspaceWidth(window.innerWidth - e.clientX);
    };
    const onUp = () => {
      draggingRef.current = false;
      document.body.style.cursor = '';
    };
    window.addEventListener('mousemove', onMove);
    window.addEventListener('mouseup', onUp);
    return () => {
      window.removeEventListener('mousemove', onMove);
      window.removeEventListener('mouseup', onUp);
    };
  }, [setWorkspaceWidth]);

  const refreshTree = () => {
    setTreeError(null);
    void queryClient.invalidateQueries({ queryKey: ['workspace'] });
  };

  const createFileMut = useMutation({
    mutationFn: ({ path, content }: { path: string; content: string }) =>
      api.workspaceWriteFile(path, content),
    onSuccess: (created) => {
      refreshTree();
      openWorkspaceFile(created.path);
    },
    onError: (err) => setTreeError(err instanceof ApiClientError ? err.message : '创建文件失败'),
  });

  const mkdirMut = useMutation({
    mutationFn: (path: string) => api.workspaceMkdir(path),
    onSuccess: refreshTree,
    onError: (err) => setTreeError(err instanceof ApiClientError ? err.message : '创建目录失败'),
  });

  const moveMut = useMutation({
    mutationFn: ({ fromPath, toPath }: { fromPath: string; toPath: string }) =>
      api.workspaceMove(fromPath, toPath),
    onSuccess: refreshTree,
    onError: (err) => setTreeError(err instanceof ApiClientError ? err.message : '移动失败'),
  });

  const deleteMut = useMutation({
    mutationFn: ({ path, recursive }: { path: string; recursive: boolean }) =>
      api.workspaceDelete(path, recursive),
    onSuccess: refreshTree,
    onError: (err) => setTreeError(err instanceof ApiClientError ? err.message : '删除失败'),
  });

  const uploadMut = useMutation({
    mutationFn: ({ path, file }: { path: string; file: File }) => api.workspaceUpload(path, file),
    onSuccess: (created) => {
      refreshTree();
      openWorkspaceFile(created.path);
    },
    onError: (err) => setTreeError(err instanceof ApiClientError ? err.message : '上传失败'),
  });

  if (!workspaceOpen) {
    return null;
  }

  const promptCreateFile = (baseDir = '') => {
    const raw = window.prompt('输入新文件路径（如 weekly-plan.md）', baseDir ? `${baseDir}/untitled.md` : 'untitled.md');
    if (raw?.trim()) createFileMut.mutate({ path: raw.trim(), content: '' });
  };

  const promptCreateFolder = (baseDir = '') => {
    const raw = window.prompt('输入新目录路径', baseDir ? `${baseDir}/notes` : 'notes');
    if (raw?.trim()) mkdirMut.mutate(raw.trim());
  };

  const toggleDir = async (node: WorkspaceTreeNode) => {
    const open = Boolean(expanded[node.path]);
    if (open) {
      setExpanded((m) => ({ ...m, [node.path]: false }));
      return;
    }
    setExpanded((m) => ({ ...m, [node.path]: true }));
    if (node.children.length === 0 && node.hasChildren) {
      try {
        const kids = await api.workspaceTree(node.path, 2);
        setLazyChildren((m) => ({ ...m, [node.path]: kids }));
      } catch {
        // ignore
      }
    }
  };

  const renderTree = (nodes: WorkspaceTreeNode[], depth: number) =>
    nodes.map((node) => {
      const isDir = isDirectoryNode(node.nodeType);
      const isOpen = Boolean(expanded[node.path]);
      const children = lazyChildren[node.path] ?? node.children;
      const selected = !isDir && activeFilePath === node.path;

      return (
        <div key={node.path}>
          <ContextMenu>
            <ContextMenuTrigger asChild>
              <div
                style={{ paddingLeft: `${depth * 12 + 8}px` }}
                onClick={() => (isDir ? void toggleDir(node) : openWorkspaceFile(node.path))}
                className={cn(
                  'flex cursor-pointer items-center gap-1.5 rounded-lg py-1.5 pr-2 text-xs transition-colors',
                  selected
                    ? 'bg-primary/12 font-medium text-primary'
                    : 'text-foreground/80 hover:bg-accent hover:text-foreground',
                )}
              >
                {isDir ? (
                  isOpen ? (
                    <ChevronDown className="h-3.5 w-3.5 shrink-0 text-muted-foreground" />
                  ) : (
                    <ChevronRight className="h-3.5 w-3.5 shrink-0 text-muted-foreground" />
                  )
                ) : (
                  <FileTypeIcon name={node.name} />
                )}
                <span className="min-w-0 flex-1 truncate">{node.name}</span>
              </div>
            </ContextMenuTrigger>
            <ContextMenuContent>
              {isDir && (
                <>
                  <ContextMenuItem onClick={() => promptCreateFile(node.path)}>
                    <FilePlus className="h-3.5 w-3.5 text-muted-foreground" />
                    新建文件
                  </ContextMenuItem>
                  <ContextMenuItem onClick={() => promptCreateFolder(node.path)}>
                    <FolderPlus className="h-3.5 w-3.5 text-muted-foreground" />
                    新建子目录
                  </ContextMenuItem>
                  <ContextMenuSeparator />
                </>
              )}
              <ContextMenuItem
                onClick={() => {
                  const next = window.prompt('输入新路径', node.path);
                  if (next?.trim() && next.trim() !== node.path) {
                    moveMut.mutate({ fromPath: node.path, toPath: next.trim() });
                  }
                }}
              >
                <Pencil className="h-3.5 w-3.5 text-muted-foreground" />
                重命名 / 移动
              </ContextMenuItem>
              {!isDir && (
                <ContextMenuItem asChild>
                  <a href={api.workspaceDownloadUrl(node.path)}>
                    <Download className="h-3.5 w-3.5 text-muted-foreground" />
                    下载文件
                  </a>
                </ContextMenuItem>
              )}
              <ContextMenuSeparator />
              <ContextMenuItem
                onClick={() => deleteMut.mutate({ path: node.path, recursive: isDir })}
                className="text-destructive focus:text-destructive"
              >
                <Trash2 className="h-3.5 w-3.5" />
                删除
              </ContextMenuItem>
            </ContextMenuContent>
          </ContextMenu>

          {isDir && isOpen && children.length > 0 && renderTree(children, depth + 1)}
        </div>
      );
    });

  const rootNodes = treeQuery.data ?? [];

  return (
    <section
      style={{ width: `${workspaceWidth}px` }}
      className="relative flex h-full shrink-0 flex-col border-l border-border bg-card"
    >
      {/* Left Drag Resize Handle */}
      <div
        onMouseDown={() => {
          draggingRef.current = true;
          document.body.style.cursor = 'col-resize';
        }}
        className="absolute bottom-0 left-0 top-0 z-20 w-1 cursor-col-resize transition hover:bg-primary/40"
      />

      {/* Header */}
      <div className="flex h-14 shrink-0 items-center justify-between border-b border-border px-3.5">
        <div className="flex items-center gap-2">
          <span className="text-sm font-semibold text-foreground">工作区</span>
          <Badge variant="outline" className="text-[10px]">
            实时同步
          </Badge>
        </div>
        <div className="flex items-center gap-0.5">
          <Button variant="ghost" size="icon-sm" title="新建文件" onClick={() => promptCreateFile()}>
            <FilePlus className="h-3.5 w-3.5" />
          </Button>
          <Button variant="ghost" size="icon-sm" title="新建目录" onClick={() => promptCreateFolder()}>
            <FolderPlus className="h-3.5 w-3.5" />
          </Button>
          <Button
            variant="ghost"
            size="icon-sm"
            title="上传文件"
            onClick={() => fileInputRef.current?.click()}
          >
            <Upload className="h-3.5 w-3.5" />
          </Button>
          <Button variant="ghost" size="icon-sm" title="刷新" onClick={refreshTree}>
            <RefreshCw className="h-3.5 w-3.5" />
          </Button>
          <Button
            variant="ghost"
            size="icon-sm"
            title="关闭工作区"
            onClick={() => setWorkspaceOpen(false)}
          >
            <X className="h-4 w-4" />
          </Button>
        </div>
      </div>

      <input
        ref={fileInputRef}
        type="file"
        className="hidden"
        onChange={(e) => {
          const f = e.target.files?.[0];
          if (f) {
            uploadMut.mutate({ path: f.name, file: f });
            e.target.value = '';
          }
        }}
      />

      {/* Inner Split: Compact File Tree + File Preview/Editor */}
      <div className="flex min-h-0 flex-1">
        <div className="w-[188px] shrink-0 overflow-y-auto border-r border-border bg-sidebar/50 p-2">
          {treeError && (
            <div className="mb-2 rounded-lg border border-destructive/30 bg-destructive/10 px-2 py-1.5 text-[11px] text-destructive">
              {treeError}
            </div>
          )}
          {rootNodes.length === 0 ? (
            <div className="py-10 text-center text-xs text-muted-foreground">
              暂无文件
              <div className="mt-2">
                <button
                  type="button"
                  onClick={() => promptCreateFile()}
                  className="font-medium text-primary hover:underline"
                >
                  创建文件
                </button>
              </div>
            </div>
          ) : (
            <div className="space-y-0.5">{renderTree(rootNodes, 0)}</div>
          )}
        </div>

        <div className="min-w-0 flex-1 overflow-hidden">
          {activeFilePath ? (
            <WorkspaceFilePane
              key={activeFilePath}
              filePath={activeFilePath}
              workspaceRevision={workspaceRevision}
              lastChangedPaths={lastChangedPaths}
            />
          ) : (
            <div className="flex h-full flex-col items-center justify-center px-6 text-center text-xs text-muted-foreground">
              <FileText className="mb-2.5 h-8 w-8 text-muted-foreground/40" />
              <p>选择左侧文件预览或编辑</p>
              <p className="mt-1 text-[11px] opacity-80">支持 Markdown 渲染、CSV 表格视图与 ETag 并发保护</p>
            </div>
          )}
        </div>
      </div>
    </section>
  );
}

function WorkspaceFilePane({
  filePath,
  workspaceRevision,
  lastChangedPaths,
}: {
  filePath: string;
  workspaceRevision: number;
  lastChangedPaths: string[];
}) {
  const queryClient = useQueryClient();
  const lower = filePath.toLowerCase();
  const isMarkdown = lower.endsWith('.md') || lower.endsWith('.markdown');
  const isCsv = lower.endsWith('.csv');

  const [mode, setMode] = useState<'preview' | 'edit'>(isMarkdown || isCsv ? 'preview' : 'edit');
  const [draft, setDraft] = useState('');
  const [etag, setEtag] = useState('');
  const [dirty, setDirty] = useState(false);
  const [savedNotice, setSavedNotice] = useState(false);
  const [externalUpdated, setExternalUpdated] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const fileQuery = useQuery({
    queryKey: ['workspace', 'file', filePath],
    queryFn: () => api.workspaceReadFile(filePath),
  });

  useEffect(() => {
    if (!fileQuery.data || dirty) return;
    setDraft(fileQuery.data.content);
    setEtag(fileQuery.data.etag);
    setExternalUpdated(false);
  }, [fileQuery.data, dirty]);

  useEffect(() => {
    if (workspaceRevision === 0 || !lastChangedPaths.includes(filePath)) return;
    if (dirty) setExternalUpdated(true);
    else void fileQuery.refetch();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [workspaceRevision]);

  const saveMut = useMutation({
    mutationFn: () => api.workspaceWriteFile(filePath, draft, etag || undefined),
    onSuccess: (saved) => {
      setEtag(saved.etag);
      setDirty(false);
      setExternalUpdated(false);
      setError(null);
      setSavedNotice(true);
      setTimeout(() => setSavedNotice(false), 1500);
      void queryClient.invalidateQueries({ queryKey: ['workspace', 'file', filePath] });
    },
    onError: (err) => {
      if (err instanceof ApiClientError && err.status === 409) {
        setError('文件已被其他会话或 Agent 更新（ETag 冲突），请先刷新。');
        setExternalUpdated(true);
      } else {
        setError(err instanceof ApiClientError ? err.message : '保存失败');
      }
    },
  });

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 's') {
        e.preventDefault();
        if (dirty && !saveMut.isPending) saveMut.mutate();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [dirty, saveMut]);

  const csvRows = useMemo(() => (isCsv ? parseCsv(draft) : []), [isCsv, draft]);

  if (fileQuery.isLoading) {
    return (
      <div className="flex h-full items-center justify-center text-xs text-muted-foreground">
        正在读取 {filePath}...
      </div>
    );
  }

  if (fileQuery.isError || !fileQuery.data) {
    return (
      <div className="flex h-full flex-col items-center justify-center gap-2 text-xs text-destructive">
        <span>无法读取 {filePath}</span>
        <Button variant="outline" size="sm" onClick={() => void fileQuery.refetch()}>
          重试
        </Button>
      </div>
    );
  }

  const file = fileQuery.data;

  return (
    <div className="flex h-full flex-col">
      <div className="flex h-11 shrink-0 items-center justify-between gap-2 border-b border-border px-3">
        <div className="flex min-w-0 items-center gap-1.5 text-xs">
          <span className="truncate font-mono font-medium text-foreground">{file.path}</span>
          <Badge variant="secondary" className="font-mono text-[10px]">
            v{file.version}
          </Badge>
        </div>

        <div className="flex shrink-0 items-center gap-1.5">
          {(isMarkdown || isCsv) && (
            <Tabs value={mode} onValueChange={(v) => setMode(v as 'preview' | 'edit')}>
              <TabsList className="h-7">
                <TabsTrigger value="preview" className="h-6 px-2 text-[11px]">
                  {isCsv ? <Table2 className="h-3 w-3" /> : <Eye className="h-3 w-3" />}
                  {isCsv ? '表格' : '预览'}
                </TabsTrigger>
                <TabsTrigger value="edit" className="h-6 px-2 text-[11px]">
                  <Code2 className="h-3 w-3" />
                  源码
                </TabsTrigger>
              </TabsList>
            </Tabs>
          )}

          {file.isText && (
            <Button
              size="sm"
              className="h-7 px-2.5 text-xs"
              disabled={!dirty || saveMut.isPending}
              onClick={() => saveMut.mutate()}
            >
              {savedNotice ? <Check className="h-3.5 w-3.5" /> : <Save className="h-3.5 w-3.5" />}
              {savedNotice ? '已保存' : '保存'}
            </Button>
          )}
        </div>
      </div>

      {externalUpdated && (
        <div className="flex items-center justify-between border-b border-primary/20 bg-primary/8 px-3 py-1.5 text-xs text-primary">
          <span>该文件已在后台更新</span>
          <Button
            variant="ghost"
            size="sm"
            className="h-6 px-2 text-[11px] text-primary"
            onClick={() => {
              setDirty(false);
              setError(null);
              void fileQuery.refetch();
            }}
          >
            <RefreshCw className="h-3 w-3" />
            拉取最新
          </Button>
        </div>
      )}

      {error && (
        <div className="border-b border-destructive/25 bg-destructive/10 px-3 py-1.5 text-xs text-destructive">
          {error}
        </div>
      )}

      <div className="min-h-0 flex-1 overflow-auto bg-background">
        {!file.isText ? (
          <div className="flex h-full flex-col items-center justify-center gap-3 text-xs text-muted-foreground">
            <span>二进制文件（{file.mimeType} · {file.sizeBytes} bytes）</span>
            <Button asChild size="sm">
              <a href={api.workspaceDownloadUrl(file.path)}>下载查看</a>
            </Button>
          </div>
        ) : mode === 'preview' && isMarkdown ? (
          <div className="p-5">
            <MarkdownRenderer content={draft || '*空 Markdown 文件*'} />
          </div>
        ) : mode === 'preview' && isCsv ? (
          <div className="p-4">
            {csvRows.length === 0 ? (
              <div className="text-xs text-muted-foreground">空 CSV 文件</div>
            ) : (
              <div className="overflow-x-auto rounded-xl border border-border">
                <table className="w-full border-collapse text-left text-xs">
                  <thead>
                    <tr className="border-b border-border bg-muted text-muted-foreground">
                      {csvRows[0].map((h, i) => (
                        <th key={i} className="px-3 py-2 font-medium">
                          {h}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {csvRows.slice(1).map((row, ri) => (
                      <tr key={ri} className="border-b border-border last:border-none hover:bg-muted/40">
                        {csvRows[0].map((_, ci) => (
                          <td key={ci} className="px-3 py-2 text-foreground">
                            {row[ci] ?? ''}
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
              if (!dirty) setDirty(true);
            }}
            spellCheck={false}
            className="h-full w-full resize-none bg-background p-4 font-mono text-[13px] leading-relaxed text-foreground outline-none"
          />
        )}
      </div>
    </div>
  );
}

function FileTypeIcon({ name }: { name: string }) {
  const lower = name.toLowerCase();
  if (lower === 'readme.md') return <Info className="h-3.5 w-3.5 shrink-0 text-sky-500" />;
  if (lower.endsWith('.md') || lower.endsWith('.markdown')) {
    return <FileText className="h-3.5 w-3.5 shrink-0 text-sky-500" />;
  }
  if (lower.endsWith('.csv')) {
    return <FileSpreadsheet className="h-3.5 w-3.5 shrink-0 text-emerald-500" />;
  }
  if (
    lower.endsWith('.ts') ||
    lower.endsWith('.tsx') ||
    lower.endsWith('.js') ||
    lower.endsWith('.json') ||
    lower.endsWith('.java') ||
    lower.endsWith('.py') ||
    lower.endsWith('.go') ||
    lower.endsWith('.rs')
  ) {
    return <FileCode2 className="h-3.5 w-3.5 shrink-0 text-amber-500" />;
  }
  return <FileText className="h-3.5 w-3.5 shrink-0 text-muted-foreground" />;
}
