import { create } from 'zustand';

export type AuthDialogMode = 'login' | 'register' | null;

interface WorkbenchState {
  sidebarOpen: boolean;
  activeConversationId: string | null;
  workspaceOpen: boolean;
  workspaceWidth: number;
  activeFilePath: string | null;
  searchOpen: boolean;
  schedulesOpen: boolean;
  settingsOpen: boolean;
  authDialogMode: AuthDialogMode;
  workspaceRevision: number;
  lastChangedPaths: string[];
  runningConversations: Record<string, boolean>;

  setSidebarOpen: (open: boolean) => void;
  toggleSidebar: () => void;
  selectConversation: (conversationId: string | null) => void;
  startNewChat: () => void;
  setWorkspaceOpen: (open: boolean) => void;
  toggleWorkspace: () => void;
  setWorkspaceWidth: (width: number) => void;
  openWorkspaceFile: (path: string) => void;
  setSearchOpen: (open: boolean) => void;
  setSchedulesOpen: (open: boolean) => void;
  setSettingsOpen: (open: boolean) => void;
  openAuthDialog: (mode: 'login' | 'register') => void;
  closeAuthDialog: () => void;
  notifyWorkspaceChanged: (paths: string[]) => void;
  setConversationRunning: (conversationId: string, running: boolean) => void;
}

export const useWorkbenchStore = create<WorkbenchState>((set) => ({
  sidebarOpen: true,
  activeConversationId: null,
  workspaceOpen: false,
  workspaceWidth: 520,
  activeFilePath: null,
  searchOpen: false,
  schedulesOpen: false,
  settingsOpen: false,
  authDialogMode: null,
  workspaceRevision: 0,
  lastChangedPaths: [],
  runningConversations: {},

  setSidebarOpen: (open) => set({ sidebarOpen: open }),
  toggleSidebar: () => set((s) => ({ sidebarOpen: !s.sidebarOpen })),
  selectConversation: (conversationId) => set({ activeConversationId: conversationId }),
  startNewChat: () => set({ activeConversationId: null }),
  setWorkspaceOpen: (open) => set({ workspaceOpen: open }),
  toggleWorkspace: () => set((s) => ({ workspaceOpen: !s.workspaceOpen })),
  setWorkspaceWidth: (width) => set({ workspaceWidth: Math.max(360, Math.min(820, width)) }),
  openWorkspaceFile: (path) => set({ workspaceOpen: true, activeFilePath: path }),
  setSearchOpen: (open) => set({ searchOpen: open }),
  setSchedulesOpen: (open) => set({ schedulesOpen: open }),
  setSettingsOpen: (open) => set({ settingsOpen: open }),
  openAuthDialog: (mode) => set({ authDialogMode: mode }),
  closeAuthDialog: () => set({ authDialogMode: null }),
  notifyWorkspaceChanged: (paths) =>
    set((s) => ({
      workspaceRevision: s.workspaceRevision + 1,
      lastChangedPaths: paths,
    })),
  setConversationRunning: (conversationId, running) =>
    set((s) => ({
      runningConversations: { ...s.runningConversations, [conversationId]: running },
    })),
}));
