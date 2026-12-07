import { create } from 'zustand';

export type SidebarView = 'chat' | 'files' | 'schedules' | 'extensions' | 'search';

export type TabKind = 'chat' | 'file' | 'settings';

export interface WorkbenchTab {
  id: string;
  kind: TabKind;
  title: string;
  conversationId?: string;
  filePath?: string;
  dirty?: boolean;
}

interface WorkbenchState {
  sidebarView: SidebarView;
  sidebarCollapsed: boolean;
  tabs: WorkbenchTab[];
  activeTabId: string | null;
  history: string[];
  historyIndex: number;
  workspaceRevision: number;
  lastChangedPaths: string[];
  runningConversations: Record<string, boolean>;

  setSidebarView: (view: SidebarView) => void;
  toggleSidebar: () => void;
  openConversationTab: (conversationId: string, title: string) => void;
  openDraftChatTab: () => void;
  bindDraftTabToConversation: (tabId: string, conversationId: string, title: string) => void;
  openFileTab: (filePath: string) => void;
  openSettingsTab: () => void;
  activateTab: (tabId: string) => void;
  closeTab: (tabId: string) => void;
  updateTabTitle: (tabId: string, title: string) => void;
  setTabDirty: (tabId: string, dirty: boolean) => void;
  goBack: () => void;
  goForward: () => void;
  notifyWorkspaceChanged: (paths: string[]) => void;
  setConversationRunning: (conversationId: string, running: boolean) => void;
}

let draftCounter = 1;

function pushHistory(state: WorkbenchState, tabId: string): { history: string[]; historyIndex: number } {
  if (state.history[state.historyIndex] === tabId) {
    return { history: state.history, historyIndex: state.historyIndex };
  }
  const next = state.history.slice(0, state.historyIndex + 1);
  next.push(tabId);
  if (next.length > 40) next.shift();
  return { history: next, historyIndex: next.length - 1 };
}

export const useWorkbenchStore = create<WorkbenchState>((set, get) => ({
  sidebarView: 'chat',
  sidebarCollapsed: false,
  tabs: [{ id: 'draft-0', kind: 'chat', title: '新会话' }],
  activeTabId: 'draft-0',
  history: ['draft-0'],
  historyIndex: 0,
  workspaceRevision: 0,
  lastChangedPaths: [],
  runningConversations: {},

  setSidebarView: (view) => set({ sidebarView: view, sidebarCollapsed: false }),

  toggleSidebar: () => set((s) => ({ sidebarCollapsed: !s.sidebarCollapsed })),

  openConversationTab: (conversationId, title) => {
    const state = get();
    const existing = state.tabs.find((t) => t.kind === 'chat' && t.conversationId === conversationId);
    if (existing) {
      set({
        activeTabId: existing.id,
        tabs: state.tabs.map((t) => (t.id === existing.id ? { ...t, title } : t)),
        ...pushHistory(state, existing.id),
      });
      return;
    }
    const id = `chat:${conversationId}`;
    const nextTab: WorkbenchTab = { id, kind: 'chat', title: title || 'New Conversation', conversationId };
    // Reuse a lone untouched draft tab for cleaner UX.
    const replaceSingleDraft =
      state.tabs.length === 1 && state.tabs[0].kind === 'chat' && !state.tabs[0].conversationId;
    const tabs = replaceSingleDraft ? [nextTab] : [...state.tabs, nextTab];
    set({
      tabs,
      activeTabId: id,
      ...pushHistory(state, id),
    });
  },

  openDraftChatTab: () => {
    const state = get();
    const id = `draft-${draftCounter++}`;
    const nextTab: WorkbenchTab = { id, kind: 'chat', title: '新会话' };
    set({
      tabs: [...state.tabs, nextTab],
      activeTabId: id,
      ...pushHistory(state, id),
    });
  },

  bindDraftTabToConversation: (tabId, conversationId, title) => {
    set((s) => ({
      tabs: s.tabs.map((t) =>
        t.id === tabId
          ? { ...t, conversationId, title: title || t.title }
          : t,
      ),
    }));
  },

  openFileTab: (filePath) => {
    const state = get();
    const existing = state.tabs.find((t) => t.kind === 'file' && t.filePath === filePath);
    if (existing) {
      set({ activeTabId: existing.id, ...pushHistory(state, existing.id) });
      return;
    }
    const fileName = filePath.split('/').pop() || filePath;
    const id = `file:${filePath}`;
    const nextTab: WorkbenchTab = { id, kind: 'file', title: fileName, filePath };
    set({
      tabs: [...state.tabs, nextTab],
      activeTabId: id,
      ...pushHistory(state, id),
    });
  },

  openSettingsTab: () => {
    const state = get();
    const existing = state.tabs.find((t) => t.kind === 'settings');
    if (existing) {
      set({ activeTabId: existing.id, ...pushHistory(state, existing.id) });
      return;
    }
    const id = 'settings:main';
    set({
      tabs: [...state.tabs, { id, kind: 'settings', title: '工作台设置' }],
      activeTabId: id,
      ...pushHistory(state, id),
    });
  },

  activateTab: (tabId) => {
    const state = get();
    if (!state.tabs.some((t) => t.id === tabId)) return;
    set({ activeTabId: tabId, ...pushHistory(state, tabId) });
  },

  closeTab: (tabId) => {
    const state = get();
    const idx = state.tabs.findIndex((t) => t.id === tabId);
    if (idx === -1) return;
    const remaining = state.tabs.filter((t) => t.id !== tabId);
    if (remaining.length === 0) {
      const fresh: WorkbenchTab = { id: `draft-${draftCounter++}`, kind: 'chat', title: '新会话' };
      set({
        tabs: [fresh],
        activeTabId: fresh.id,
        history: [fresh.id],
        historyIndex: 0,
      });
      return;
    }
    let nextActive = state.activeTabId;
    if (state.activeTabId === tabId) {
      nextActive = remaining[Math.max(0, idx - 1)].id;
    }
    const filteredHistory = state.history.filter((h) => h !== tabId);
    set({
      tabs: remaining,
      activeTabId: nextActive,
      history: filteredHistory.length > 0 ? filteredHistory : [nextActive!],
      historyIndex: Math.max(0, filteredHistory.length - 1),
    });
  },

  updateTabTitle: (tabId, title) =>
    set((s) => ({
      tabs: s.tabs.map((t) => (t.id === tabId ? { ...t, title } : t)),
    })),

  setTabDirty: (tabId, dirty) =>
    set((s) => ({
      tabs: s.tabs.map((t) => (t.id === tabId ? { ...t, dirty } : t)),
    })),

  goBack: () => {
    const state = get();
    for (let i = state.historyIndex - 1; i >= 0; i--) {
      const target = state.history[i];
      if (state.tabs.some((t) => t.id === target)) {
        set({ activeTabId: target, historyIndex: i });
        return;
      }
    }
  },

  goForward: () => {
    const state = get();
    for (let i = state.historyIndex + 1; i < state.history.length; i++) {
      const target = state.history[i];
      if (state.tabs.some((t) => t.id === target)) {
        set({ activeTabId: target, historyIndex: i });
        return;
      }
    }
  },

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
