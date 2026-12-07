import { useEffect } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthDialog } from '@/components/AuthDialog';
import { ChatCanvas } from '@/components/ChatCanvas';
import { ChatGptSidebar } from '@/components/ChatGptSidebar';
import { TooltipProvider } from '@/components/ui/tooltip';
import {
  CommandSearchDialog,
  SchedulesDialog,
  SettingsDialog,
} from '@/components/WorkbenchDialogs';
import { WorkspaceCanvas } from '@/components/WorkspaceCanvas';
import { useGlobalEventStream } from '@/hooks/useGlobalEventStream';
import { useAuthStore } from '@/store/authStore';

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: 1,
      refetchOnWindowFocus: false,
    },
  },
});

function WorkbenchApp() {
  const user = useAuthStore((s) => s.user);
  const bootstrap = useAuthStore((s) => s.bootstrap);

  useEffect(() => {
    void bootstrap();
  }, [bootstrap]);

  useGlobalEventStream(Boolean(user));

  return (
    <TooltipProvider delayDuration={200}>
      <div className="flex h-screen w-screen overflow-hidden bg-background text-foreground">
        <ChatGptSidebar />
        <ChatCanvas />
        <WorkspaceCanvas />
      </div>

      <AuthDialog />
      <CommandSearchDialog />
      <SchedulesDialog />
      <SettingsDialog />
    </TooltipProvider>
  );
}

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <WorkbenchApp />
    </QueryClientProvider>
  );
}
