import { useEffect } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthScreen } from '@/components/AuthScreen';
import { ChatSidebar } from '@/components/ChatSidebar';
import { ChatTabView } from '@/components/ChatTabView';
import { FileTabView } from '@/components/FileTabView';
import {
  ExtensionsSidebar,
  SchedulesSidebar,
  SearchSidebar,
  SettingsTabView,
} from '@/components/SecondarySidebars';
import { WorkbenchShell } from '@/components/WorkbenchShell';
import { WorkspaceSidebar } from '@/components/WorkspaceSidebar';
import { useAuthStore } from '@/store/authStore';

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: 1,
      refetchOnWindowFocus: false,
    },
  },
});

function RootView() {
  const { user, bootstrapping, bootstrap } = useAuthStore();

  useEffect(() => {
    void bootstrap();
  }, [bootstrap]);

  if (bootstrapping) {
    return (
      <div className="flex h-screen items-center justify-center bg-[#0b0c0e] text-xs text-zinc-500">
        正在加载 Yuki Workspace...
      </div>
    );
  }

  if (!user) {
    return <AuthScreen />;
  }

  return (
    <WorkbenchShell
      renderSidebar={(view) => {
        switch (view) {
          case 'chat':
            return <ChatSidebar />;
          case 'files':
            return <WorkspaceSidebar />;
          case 'schedules':
            return <SchedulesSidebar />;
          case 'extensions':
            return <ExtensionsSidebar />;
          case 'search':
            return <SearchSidebar />;
        }
      }}
      renderTab={(tab) => {
        switch (tab.kind) {
          case 'chat':
            return <ChatTabView key={tab.id} tab={tab} />;
          case 'file':
            return <FileTabView key={tab.id} tab={tab} />;
          case 'settings':
            return <SettingsTabView key={tab.id} />;
        }
      }}
    />
  );
}

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <RootView />
    </QueryClientProvider>
  );
}
