import { Loader2 } from 'lucide-react';
import { lazy, Suspense } from 'react';
import { Navigate, Route, Routes, useLocation } from 'react-router';
import { AssistantDetailPage } from '@/features/assistant/assistant-detail-page.tsx';
import { AssistantEditPage } from '@/features/assistant/assistant-edit-page.tsx';
import { AssistantMemoryPage } from '@/features/assistant/assistant-memory-page.tsx';
import { AssistantNewPage } from '@/features/assistant/assistant-new-page.tsx';
import { AssistantSchedulesPage } from '@/features/assistant/assistant-schedules-page.tsx';
import { AssistantWebhooksPage } from '@/features/assistant/assistant-webhooks-page.tsx';
import { LoginPage } from '@/features/auth/login-page.tsx';
import { OAuthCallbackPage } from '@/features/auth/oauth-callback-page.tsx';
import { OnboardingPage } from '@/features/auth/onboarding-page.tsx';
import { RegisterPage } from '@/features/auth/register-page.tsx';
import { ServerConfigPage } from '@/features/auth/server-page.tsx';
import { ChatRoomPage } from '@/features/chats/chat-room-page.tsx';
import { ChatsListPane } from '@/features/chats/chats-list-pane.tsx';
import { CreditsPage } from '@/features/profile/credits-page.tsx';
import { McpPage } from '@/features/profile/mcp-page.tsx';
import { ProfileListPane } from '@/features/profile/profile-list-pane.tsx';
import { SecurityPage } from '@/features/profile/security-page.tsx';
import { ScheduleEditorPage } from '@/features/schedules/schedule-editor-page.tsx';
import { SchedulesListPane } from '@/features/schedules/schedules-list-pane.tsx';
import { AdaptiveSplitShell, resolveActiveTab } from '@/layouts/adaptive-shell.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { ChatProvider } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const AssistantBrowserPage = lazy(
  () => import('@/features/assistant/assistant-browser-page.tsx'),
);

function EmptyDetailStage() {
  const { t } = useAppTranslation();
  return (
    <div className="flex h-full flex-col items-center justify-center gap-3 px-6 text-center select-none">
      <img src="/icon.png" alt="Yuki" className="size-[64px] rounded-[18px] opacity-85" />
      <p className="text-[15px] font-medium text-[var(--text-secondary)]">{t('chat.start')}</p>
    </div>
  );
}

function AuthenticatedShell() {
  const location = useLocation();
  const pathname = location.pathname;

  if (pathname === '/onboarding') {
    return <OnboardingPage />;
  }

  const activeTab = resolveActiveTab(pathname);
  const primaryPane =
    activeTab === 'schedules' ? (
      <SchedulesListPane />
    ) : activeTab === 'profile' ? (
      <ProfileListPane />
    ) : (
      <ChatsListPane />
    );

  const detailPane = (
    <Routes>
      <Route path="/chat/:id" element={<ChatRoomPage />} />
      <Route path="/assistant/new" element={<AssistantNewPage />} />
      <Route path="/assistant/:id" element={<AssistantDetailPage />} />
      <Route path="/assistant/:id/edit" element={<AssistantEditPage />} />
      <Route path="/assistant/:id/memory" element={<AssistantMemoryPage />} />
      <Route path="/assistant/:id/schedules" element={<AssistantSchedulesPage />} />
      <Route path="/assistant/:id/webhooks" element={<AssistantWebhooksPage />} />
      <Route
        path="/assistant/:id/browser"
        element={
          <Suspense
            fallback={
              <div className="flex h-full items-center justify-center bg-[#09090b]">
                <Loader2 className="size-6 animate-spin text-[#0A84FF]" />
              </div>
            }
          >
            <AssistantBrowserPage />
          </Suspense>
        }
      />
      <Route path="/schedule/editor" element={<ScheduleEditorPage />} />
      <Route path="/security" element={<SecurityPage />} />
      <Route path="/mcp" element={<McpPage />} />
      <Route path="/credits" element={<CreditsPage />} />
      <Route path="/server" element={<ServerConfigPage />} />
      <Route path="*" element={<EmptyDetailStage />} />
    </Routes>
  );

  return <AdaptiveSplitShell primaryPane={primaryPane} detailPane={detailPane} />;
}

export default function App() {
  const { user, loading } = useAuth();

  if (loading) {
    return (
      <main className="flex min-h-dvh items-center justify-center bg-[var(--canvas-base)]">
        <Loader2 className="size-7 animate-spin text-[var(--accent)]" aria-hidden="true" />
      </main>
    );
  }

  return (
    <Routes>
      <Route path="/auth/oauth-callback" element={<OAuthCallbackPage />} />
      {!user ? (
        <>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route path="/server" element={<ServerConfigPage />} />
          <Route path="*" element={<Navigate to="/login" replace />} />
        </>
      ) : (
        <Route
          path="*"
          element={
            <ChatProvider>
              {user.settings?.onboardingCompleted === false ? (
                <Routes>
                  <Route path="/onboarding" element={<OnboardingPage />} />
                  <Route path="*" element={<Navigate to="/onboarding" replace />} />
                </Routes>
              ) : (
                <AuthenticatedShell />
              )}
            </ChatProvider>
          }
        />
      )}
    </Routes>
  );
}
