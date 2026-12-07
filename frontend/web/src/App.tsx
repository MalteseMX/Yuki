import { useEffect } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthScreen } from '@/components/AuthScreen';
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
  const { user, bootstrapping, bootstrap, logout } = useAuthStore();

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
    <div className="flex h-screen items-center justify-center bg-[#0b0c0e] text-sm text-zinc-300">
      <span>Signed in as {user.displayName}</span>
      <button
        type="button"
        onClick={() => void logout()}
        className="ml-4 rounded-lg bg-sky-500 px-3 py-1 text-slate-950"
      >
        退出
      </button>
    </div>
  );
}

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <RootView />
    </QueryClientProvider>
  );
}
