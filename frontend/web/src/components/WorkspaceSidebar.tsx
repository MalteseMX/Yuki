import { useEffect, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ChevronDown,
  ChevronRight,
  Download,
  FileCode2,
  FilePlus,
  FileSpreadsheet,
  FileText,
  FolderPlus,
  Info,
  Pencil,
  RefreshCw,
  Trash2,
  Upload,
} from 'lucide-react';
import { api, ApiClientError } from '@/lib/api';
import { isDirectoryNode, type WorkspaceTreeNode } from '@/lib/types';
import { useWorkbenchStore } from '@/store/workbenchStore';

interface ContextMenuState {
  x: number;
  y: number;
  node: WorkspaceTreeNode;
}

export function WorkspaceSidebar() {
  const queryClient = useQueryClient();
  const { openFileTab, tabs, activeTabId, workspaceRevision } = useWorkbenchStore();

  const [expanded, setExpanded] = useState<Record<string, boolean>>({});
  const [lazyChildren, setLazyChildren] = useState<Record<string, WorkspaceTreeNode[]>>({});
  const [contextMenu, setContextMenu] = useState<ContextMenuState | null>(null);
  const [error, setError] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const treeQuery = useQuery({
    queryKey: ['workspace', 'tree', ''],
    queryFn: () => api.workspaceTree('', 2),
  });

  // Reload any already-expanded deep folders whenever SSE notifies a tree change.
  useEffect(() => {
    if (workspaceRevision === 0) return;
    const expandedDirs = Object.keys(expanded).filter((p) => expanded[p]);
    if (expandedDirs.length === 0) return;
    void Promise.all(
      expandedDirs.map(async (dirPath) => {
        try {
          const children = await api.workspaceTree(dirPath, 1);
          setLazyChildren((prev) => ({ ...prev, [dirPath]: children }));
        } catch {
          // directory might have been deleted
        }
      }),
    );
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [workspaceRevision]);

  useEffect(() => {
    if (!contextMenu) return;
    const close = () => setContextMenu(null);
    window.addEventListener('click', close);
    return () => window.removeEventListener('click', close);
  }, [contextMenu]);

  const refreshTree = () => {
    setError(null);
    void queryClient.invalidateQueries({ queryKey: ['workspace'] });
  };

  const createFileMut = useMutation({
    mutationFn: ({ path, content }: { path: string; content: string }) =>
      api.workspaceWriteFile(path, content),
    onSuccess: (created) => {
      refreshTree();
      openFileTab(created.path);
    },
    onError: (err) => setError(err instanceof ApiClientError ? err.message : '创建文件失败'),
  });

  const mkdirMut = useMutation({
    mutationFn: (path: string) => api.workspaceMkdir(path),
    onSuccess: refreshTree,
    onError: (err) => setError(err instanceof ApiClientError ? err.message : '创建目录失败'),
  });

  const moveMut = useMutation({
    mutationFn: ({ fromPath, toPath }: { fromPath: string; toPath: string }) =>
      api.workspaceMove(fromPath, toPath),
    onSuccess: refreshTree,
    onError: (err) => setError(err instanceof ApiClientError ? err.message : '移动失败'),
  });

  const deleteMut = useMutation({
    mutationFn: ({ path, recursive }: { path: string; recursive: boolean }) =>
      api.workspaceDelete(path, recursive),
    onSuccess: refreshTree,
    onError: (err) => setError(err instanceof ApiClientError ? err.message : '删除失败'),
  });

  const uploadMut = useMutation({
    mutationFn: ({ path, file }: { path: string; file: File }) => api.workspaceUpload(path, file),
    onSuccess: (created) => {
      refreshTree();
      openFileTab(created.path);
    },
    onError: (err) => setError(err instanceof ApiClientError ? err.message : '上传失败'),
  });

  const promptCreateFile = (baseDir = '') => {
    const raw = window.prompt('输入新文件路径（如 weekly-plan.md）', baseDir ? `${baseDir}/untitled.md` : 'untitled.md');
    if (!raw?.trim()) return;
    createFileMut.mutate({ path: raw.trim(), content: '' });
  };

  const promptCreateFolder = (baseDir = '') => {
    const raw = window.prompt('输入新目录路径', baseDir ? `${baseDir}/new-folder` : 'notes');
    if (!raw?.trim()) return;
    mkdirMut.mutate(raw.trim());
  };

  const toggleDirectory = async (node: WorkspaceTreeNode) => {
    const isOpen = Boolean(expanded[node.path]);
    if (isOpen) {
      setExpanded((prev) => ({ ...prev, [node.path]: false }));
      return;
    }
    setExpanded((prev) => ({ ...prev, [node.path]: true }));
    if (node.children.length === 0 && node.hasChildren) {
      try {
        const loaded = await api.workspaceTree(node.path, 2);
        setLazyChildren((prev) => ({ ...prev, [node.path]: loaded }));
      } catch {
        // ignore
      }
    }
  };

  const activeFilePath = tabs.find((t) => t.id === activeTabId)?.filePath;
  const rootNodes = treeQuery.data ?? [];

  const renderNodes = (nodes: WorkspaceTreeNode[], depth: number) =>
    nodes.map((node) => {
      const isDir = isDirectoryNode(node.nodeType);
      const isOpen = Boolean(expanded[node.path]);
      const children = lazyChildren[node.path] ?? node.children;
      const isSelected = !isDir && activeFilePath === node.path;

      return (
        <div key={node.path}>
          <div
            style={{ paddingLeft: `${depth * 14 + 8}px` }}
            onClick={() => {
              if (isDir) {
                void toggleDirectory(node);
              } else {
                openFileTab(node.path);
              }
            }}
            onContextMenu={(e) => {
              e.preventDefault();
              setContextMenu({ x: e.clientX, y: e.clientY, node });
            }}
            className={`group flex cursor-pointer items-center gap-1.5 rounded-lg py-1.5 pr-2 text-xs transition ${
              isSelected
                ? 'bg-sky-500/15 text-sky-200'
                : 'text-zinc-300 hover:bg-white/[0.05] hover:text-white'
            }`}
          >
            {isDir ? (
              isOpen ? (
                <ChevronDown className="h-3.5 w-3.5 shrink-0 text-zinc-500" />
              ) : (
                <ChevronRight className="h-3.5 w-3.5 shrink-0 text-zinc-500" />
              )
            ) : (
              <FileTypeIcon name={node.name} />
            )}
            <span className="min-w-0 flex-1 truncate">{node.name}</span>
          </div>

          {isDir && isOpen && children.length > 0 && renderNodes(children, depth + 1)}
        </div>
      );
    });

  return (
    <div className="pt-1">
      <div className="flex items-center justify-between px-2.5 pb-2">
        <span className="text-[11px] font-medium text-zinc-400">Yuki</span>
        <div className="flex items-center gap-0.5">
          <button
            type="button"
            title="新建文件"
            onClick={() => promptCreateFile()}
            className="rounded p-1 text-zinc-500 transition hover:bg-white/[0.06] hover:text-sky-300"
          >
            <FilePlus className="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            title="新建目录"
            onClick={() => promptCreateFolder()}
            className="rounded p-1 text-zinc-500 transition hover:bg-white/[0.06] hover:text-sky-300"
          >
            <FolderPlus className="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            title="上传文件"
            onClick={() => fileInputRef.current?.click()}
            className="rounded p-1 text-zinc-500 transition hover:bg-white/[0.06] hover:text-sky-300"
          >
            <Upload className="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            title="刷新目录树"
            onClick={refreshTree}
            className="rounded p-1 text-zinc-500 transition hover:bg-white/[0.06] hover:text-sky-300"
          >
            <RefreshCw className="h-3.5 w-3.5" />
          </button>
        </div>
      </div>

      <input
        ref={fileInputRef}
        type="file"
        className="hidden"
        onChange={(e) => {
          const file = e.target.files?.[0];
          if (file) {
            uploadMut.mutate({ path: file.name, file });
            e.target.value = '';
          }
        }}
      />

      {error && (
        <div className="mx-2 mb-2 rounded-lg border border-rose-500/30 bg-rose-500/10 px-2.5 py-1.5 text-[11px] text-rose-300">
          {error}
        </div>
      )}

      {rootNodes.length === 0 ? (
        <div className="px-4 py-10 text-center text-xs text-zinc-500">
          工作区为空
          <div className="mt-2">
            <button
              type="button"
              onClick={() => promptCreateFile()}
              className="text-sky-400 hover:text-sky-300"
            >
              创建第一个文件
            </button>
          </div>
        </div>
      ) : (
        <div className="space-y-0.5">{renderNodes(rootNodes, 0)}</div>
      )}

      {/* Right-click Context Menu */}
      {contextMenu && (
        <div
          style={{ left: contextMenu.x, top: contextMenu.y }}
          className="fixed z-50 w-44 rounded-xl border border-white/[0.1] bg-[#17191e] p-1 shadow-2xl shadow-black/70"
        >
          {isDirectoryNode(contextMenu.node.nodeType) && (
            <>
              <button
                type="button"
                onClick={() => promptCreateFile(contextMenu.node.path)}
                className="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 hover:bg-white/[0.06]"
              >
                <FilePlus className="h-3.5 w-3.5 text-zinc-400" />
                新建文件
              </button>
              <button
                type="button"
                onClick={() => promptCreateFolder(contextMenu.node.path)}
                className="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 hover:bg-white/[0.06]"
              >
                <FolderPlus className="h-3.5 w-3.5 text-zinc-400" />
                新建子目录
              </button>
            </>
          )}

          <button
            type="button"
            onClick={() => {
              const target = window.prompt('输入新路径', contextMenu.node.path);
              if (target?.trim() && target.trim() !== contextMenu.node.path) {
                moveMut.mutate({ fromPath: contextMenu.node.path, toPath: target.trim() });
              }
            }}
            className="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 hover:bg-white/[0.06]"
          >
            <Pencil className="h-3.5 w-3.5 text-zinc-400" />
            重命名 / 移动
          </button>

          {!isDirectoryNode(contextMenu.node.nodeType) && (
            <a
              href={api.workspaceDownloadUrl(contextMenu.node.path)}
              className="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 hover:bg-white/[0.06]"
            >
              <Download className="h-3.5 w-3.5 text-zinc-400" />
              下载文件
            </a>
          )}

          <button
            type="button"
            onClick={() => {
              const isDir = isDirectoryNode(contextMenu.node.nodeType);
              deleteMut.mutate({ path: contextMenu.node.path, recursive: isDir });
            }}
            className="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-xs text-rose-300 hover:bg-rose-500/10"
          >
            <Trash2 className="h-3.5 w-3.5" />
            删除
          </button>
        </div>
      )}
    </div>
  );
}

function FileTypeIcon({ name }: { name: string }) {
  const lower = name.toLowerCase();
  if (lower === 'readme.md') {
    return <Info className="h-3.5 w-3.5 shrink-0 text-sky-400" />;
  }
  if (lower.endsWith('.md') || lower.endsWith('.markdown')) {
    return <FileText className="h-3.5 w-3.5 shrink-0 text-sky-400" />;
  }
  if (lower.endsWith('.csv')) {
    return <FileSpreadsheet className="h-3.5 w-3.5 shrink-0 text-emerald-400" />;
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
    return <FileCode2 className="h-3.5 w-3.5 shrink-0 text-amber-300" />;
  }
  return <FileText className="h-3.5 w-3.5 shrink-0 text-zinc-400" />;
}
