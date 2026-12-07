import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ChevronDown,
  ChevronRight,
  Folder as FolderIcon,
  MessageSquare,
  Plus,
  SlidersHorizontal,
  SquarePen,
  Trash2,
} from 'lucide-react';
import { api } from '@/lib/api';
import type { Conversation } from '@/lib/types';
import { useWorkbenchStore } from '@/store/workbenchStore';

export function ChatSidebar() {
  const queryClient = useQueryClient();
  const {
    tabs,
    activeTabId,
    runningConversations,
    openDraftChatTab,
    openConversationTab,
    openSettingsTab,
  } = useWorkbenchStore();

  const [foldersOpen, setFoldersOpen] = useState(true);
  const [recentOpen, setRecentOpen] = useState(true);
  const [expandedFolderIds, setExpandedFolderIds] = useState<Record<string, boolean>>({});
  const [creatingFolder, setCreatingFolder] = useState(false);
  const [newFolderName, setNewFolderName] = useState('');

  const foldersQuery = useQuery({
    queryKey: ['folders'],
    queryFn: () => api.listFolders(),
  });

  const conversationsQuery = useQuery({
    queryKey: ['conversations'],
    queryFn: () => api.listConversations({ archived: false, limit: 100 }),
  });

  const createFolderMut = useMutation({
    mutationFn: (name: string) => api.createFolder(name),
    onSuccess: () => {
      setNewFolderName('');
      setCreatingFolder(false);
      void queryClient.invalidateQueries({ queryKey: ['folders'] });
    },
  });

  const deleteFolderMut = useMutation({
    mutationFn: (id: string) => api.deleteFolder(id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['folders'] });
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
    },
  });

  const deleteConvMut = useMutation({
    mutationFn: (id: string) => api.deleteConversation(id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
    },
  });

  const activeConvId = tabs.find((t) => t.id === activeTabId)?.conversationId;
  const folders = foldersQuery.data ?? [];
  const conversations = conversationsQuery.data ?? [];
  const unfiled = conversations.filter((c) => !c.folderId);

  const toggleFolder = (id: string) => {
    setExpandedFolderIds((prev) => ({ ...prev, [id]: !prev[id] }));
  };

  const renderConvRow = (conv: Conversation, indented = false) => {
    const selected = conv.id === activeConvId;
    const isRunning = Boolean(runningConversations[conv.id]);
    return (
      <div
        key={conv.id}
        onClick={() => openConversationTab(conv.id, conv.title)}
        className={`group flex cursor-pointer items-center gap-2 rounded-lg py-1.5 pr-2 text-xs transition ${
          indented ? 'pl-7' : 'pl-2.5'
        } ${
          selected
            ? 'bg-sky-500/15 text-sky-200'
            : 'text-zinc-300 hover:bg-white/[0.05] hover:text-white'
        }`}
      >
        <MessageSquare className="h-3.5 w-3.5 shrink-0 text-zinc-500" />
        <span className="min-w-0 flex-1 truncate">{conv.title}</span>
        {isRunning && <span className="h-1.5 w-1.5 shrink-0 animate-pulse rounded-full bg-sky-400" />}
        <button
          type="button"
          title="删除会话"
          onClick={(e) => {
            e.stopPropagation();
            deleteConvMut.mutate(conv.id);
          }}
          className="rounded p-0.5 text-zinc-500 opacity-0 transition hover:bg-white/[0.08] hover:text-rose-300 group-hover:opacity-100"
        >
          <Trash2 className="h-3 w-3" />
        </button>
      </div>
    );
  };

  return (
    <div className="space-y-4 pt-1">
      {/* Quick Actions */}
      <div>
        <div className="px-2.5 pb-1.5 text-[11px] font-medium text-zinc-500">快捷操作</div>
        <div className="space-y-0.5">
          <button
            type="button"
            onClick={openDraftChatTab}
            className="flex w-full items-center gap-2.5 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 transition hover:bg-white/[0.06]"
          >
            <SquarePen className="h-3.5 w-3.5 text-zinc-400" />
            <span>新会话</span>
          </button>
          <button
            type="button"
            onClick={openSettingsTab}
            className="flex w-full items-center gap-2.5 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 transition hover:bg-white/[0.06]"
          >
            <SlidersHorizontal className="h-3.5 w-3.5 text-zinc-400" />
            <span>Bot 设置</span>
          </button>
        </div>
      </div>

      {/* Folders */}
      <div>
        <div className="flex items-center justify-between px-2.5 pb-1">
          <button
            type="button"
            onClick={() => setFoldersOpen((o) => !o)}
            className="flex items-center gap-1 text-[11px] font-medium text-zinc-500 hover:text-zinc-300"
          >
            <span>文件夹</span>
            {foldersOpen ? <ChevronDown className="h-3 w-3" /> : <ChevronRight className="h-3 w-3" />}
          </button>
          <button
            type="button"
            title="新建文件夹"
            onClick={() => {
              setFoldersOpen(true);
              setCreatingFolder((v) => !v);
            }}
            className="rounded p-0.5 text-zinc-500 transition hover:bg-white/[0.06] hover:text-sky-300"
          >
            <Plus className="h-3.5 w-3.5" />
          </button>
        </div>

        {creatingFolder && (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              if (newFolderName.trim()) {
                createFolderMut.mutate(newFolderName.trim());
              }
            }}
            className="mb-1.5 px-2"
          >
            <input
              autoFocus
              value={newFolderName}
              onChange={(e) => setNewFolderName(e.target.value)}
              onBlur={() => {
                if (!newFolderName.trim()) setCreatingFolder(false);
              }}
              placeholder="输入文件夹名称后回车"
              className="w-full rounded-lg border border-sky-400/40 bg-[#0d0f12] px-2.5 py-1 text-xs text-white placeholder-zinc-500 outline-none"
            />
          </form>
        )}

        {foldersOpen && (
          <div className="space-y-0.5">
            {folders.map((folder) => {
              const children = conversations.filter((c) => c.folderId === folder.id);
              const expanded = Boolean(expandedFolderIds[folder.id]);
              return (
                <div key={folder.id}>
                  <div
                    onClick={() => toggleFolder(folder.id)}
                    className="group flex cursor-pointer items-center gap-2 rounded-lg px-2.5 py-1.5 text-xs text-zinc-300 transition hover:bg-white/[0.05] hover:text-white"
                  >
                    <FolderIcon className="h-3.5 w-3.5 shrink-0 text-zinc-400" />
                    <span className="min-w-0 flex-1 truncate">{folder.name}</span>
                    {children.length > 0 && (
                      <span className="text-[10px] text-zinc-500">{children.length}</span>
                    )}
                    <button
                      type="button"
                      title="删除文件夹"
                      onClick={(e) => {
                        e.stopPropagation();
                        deleteFolderMut.mutate(folder.id);
                      }}
                      className="rounded p-0.5 text-zinc-500 opacity-0 transition hover:bg-white/[0.08] hover:text-rose-300 group-hover:opacity-100"
                    >
                      <Trash2 className="h-3 w-3" />
                    </button>
                  </div>
                  {expanded && (
                    <div className="space-y-0.5">
                      {children.length === 0 ? (
                        <div className="py-1 pl-8 text-[11px] text-zinc-600">空文件夹</div>
                      ) : (
                        children.map((c) => renderConvRow(c, true))
                      )}
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* Recent Conversations */}
      <div>
        <button
          type="button"
          onClick={() => setRecentOpen((o) => !o)}
          className="flex items-center gap-1 px-2.5 pb-1 text-[11px] font-medium text-zinc-500 hover:text-zinc-300"
        >
          <span>最近</span>
          {recentOpen ? <ChevronDown className="h-3 w-3" /> : <ChevronRight className="h-3 w-3" />}
        </button>

        {recentOpen && (
          <div className="space-y-0.5">
            {unfiled.length === 0 ? (
              <div className="py-8 text-center text-xs text-zinc-600">暂无会话</div>
            ) : (
              unfiled.map((c) => renderConvRow(c))
            )}
          </div>
        )}
      </div>
    </div>
  );
}
