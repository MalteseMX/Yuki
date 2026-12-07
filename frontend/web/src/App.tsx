import { useEffect } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthScreen } from '@/components/AuthScreen';
import { ChatSidebar } from '@/components/ChatSidebar';
import { ChatTabView } from '@/components/ChatTabView';
import { WorkbenchShell } from '@/components/WorkbenchShell';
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
        if (view === 'chat') return <ChatSidebar />;
        return <div className="px-2 py-4 text-xs text-zinc-500">Sidebar view: {view}</div>;
      }}
      renderTab={(tab) => {
        if (tab.kind === 'chat') return <ChatTabView key={tab.id} tab={tab} />;
        return (
          <div className="flex h-full items-center justify-center text-xs text-zinc-500">
            Tab: {tab.title} ({tab.kind})
          </div>
        );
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
