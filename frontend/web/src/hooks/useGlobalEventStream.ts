import { useEffect } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { subscribeSse } from '@/lib/sse';
import { useAuthStore } from '@/store/authStore';
import { useWorkbenchStore } from '@/store/workbenchStore';

/**
 * Maintains the single user-global HTTP SSE stream ({@code /api/v1/events/stream})
 * for live workspace file tree hot-refresh, conversation state updates, and credit balance updates.
 */
export function useGlobalEventStream(enabled: boolean) {
  const queryClient = useQueryClient();
  const notifyWorkspaceChanged = useWorkbenchStore((s) => s.notifyWorkspaceChanged);
  const setConversationRunning = useWorkbenchStore((s) => s.setConversationRunning);
  const refreshCredits = useAuthStore((s) => s.refreshCredits);

  useEffect(() => {
    if (!enabled) return;

    const unsubscribe = subscribeSse({
      url: '/api/v1/events/stream',
      autoReconnect: true,
      onFrame: (frame) => {
        try {
          const payload = JSON.parse(frame.data) as Record<string, unknown>;
          if (frame.event === 'workspace.tree.changed') {
            const changes = Array.isArray(payload.changes) ? payload.changes : [];
            const paths = changes
              .map((c) => (typeof c === 'object' && c && 'path' in c ? String((c as { path: string }).path) : ''))
              .filter(Boolean);
            notifyWorkspaceChanged(paths);
            void queryClient.invalidateQueries({ queryKey: ['workspace'] });
          } else if (frame.event === 'conversation.updated') {
            const convId = typeof payload.conversation_id === 'string' ? payload.conversation_id : '';
            if (convId && typeof payload.running === 'boolean') {
              setConversationRunning(convId, payload.running);
            }
            void queryClient.invalidateQueries({ queryKey: ['conversations'] });
          } else if (frame.event === 'credit.updated') {
            void refreshCredits();
          }
        } catch {
          // ignore malformed frames
        }
      },
    });

    return unsubscribe;
  }, [enabled, notifyWorkspaceChanged, queryClient, refreshCredits, setConversationRunning]);
}
