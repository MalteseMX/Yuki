import { Loader2, MessageSquarePlus } from 'lucide-react';
import { lazy, Suspense, useEffect } from 'react';
import { Navigate, Route, Routes, useLocation, useNavigate } from 'react-router';
import { Button } from '@/components/ui/button.tsx';
import { DesktopWindowControls } from '@/components/ui/window-controls.tsx';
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
import { CreditsPage } from '@/features/profile/credits-page.tsx';
import { McpPage } from '@/features/profile/mcp-page.tsx';
import { ProfileListPane } from '@/features/profile/profile-list-pane.tsx';
import { SecurityPage } from '@/features/profile/security-page.tsx';
import { ScheduleEditorPage } from '@/features/schedules/schedule-editor-page.tsx';
import { SchedulesListPane } from '@/features/schedules/schedules-list-pane.tsx';
import { useVisualViewportSync } from '@/hooks/use-visual-viewport.ts';
import { WorkbenchShell } from '@/layouts/workbench-shell.tsx';
import { WorkspaceTopBar } from '@/layouts/workspace-topbar.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { ChatProvider, useChatAssistants } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const AssistantBrowserPage = lazy(
  () => import('@/features/assistant/assistant-browser-page.tsx'),
);

function DocumentTitleSync() {
  const { pathname } = useLocation();
  const { t } = useAppTranslation();

  useEffect(() => {
    let section = '';
    if (pathname === '/login') section = t('auth.login');
    else if (pathname === '/register') section = t('auth.join');
    else if (pathname === '/server') section = t('auth.serverAddress');
    else if (pathname === '/onboarding') section = t('onboarding.title');
    else if (pathname.startsWith('/chat/')) section = t('chat.conversation');
    else if (pathname === '/assistant/new') section = t('assistant.new');
    else if (pathname.endsWith('/edit')) section = t('assistant.edit');
    else if (pathname.endsWith('/memory')) section = t('assistant.memory');
    else if (pathname.endsWith('/webhooks')) section = t('webhook.title');
    else if (pathname.endsWith('/browser')) section = t('assistant.browser');
    else if (pathname.endsWith('/schedules') || pathname.startsWith('/schedules'))
      section = t('tabs.schedules');
    else if (pathname.startsWith('/assistant/')) section = t('assistant.details');
    else if (pathname.startsWith('/schedule/editor')) section = t('schedule.title');
    else if (pathname.startsWith('/credits')) section = t('credits.title');
    else if (pathname.startsWith('/mcp')) section = t('mcp.extensions');
    else if (pathname.startsWith('/security')) section = t('security.title');
    else if (pathname.startsWith('/profile') || pathname.startsWith('/settings'))
      section = t('tabs.profile');
    else section = t('tabs.messages');

    document.title = section ? `${section} · Yuki` : 'Yuki';
  }, [pathname, t]);

  return null;
}

function EmptyChatStage() {
  const { t } = useAppTranslation();
  const navigate = useNavigate();
  const { assistants } = useChatAssistants();
  const activeAssistants = assistants.filter((a) => !a.archived);

  return (
    <div className="flex h-full flex-col bg-(--bg)">
      <WorkspaceTopBar title={t('tabs.messages')} />
      <div className="flex flex-1 flex-col items-center justify-center gap-3 px-6 text-center select-none">
        <img
          src="/icon.png"
          alt="Yuki"
          className="size-14 rounded-2xl object-cover opacity-90 shadow-sm"
        />
        <div className="space-y-1">
          <h1 className="m-0 text-[16px] font-semibold text-foreground">
            {activeAssistants.length === 0 ? t('chats.empty') : t('chat.start')}
          </h1>
        </div>
        <div className="pt-2">
          <Button type="button" onClick={() => navigate('/assistant/new')}>
            <MessageSquarePlus className="size-4" />
            {activeAssistants.length === 0 ? t('chats.createFirst') : t('assistant.new')}
          </Button>
        </div>
      </div>
    </div>
  );
}

function AuthenticatedShell() {
  const location = useLocation();
  if (location.pathname === '/onboarding') {
    return <OnboardingPage />;
  }

  return (
    <WorkbenchShell>
      <Routes>
        <Route path="/" element={<EmptyChatStage />} />
        <Route path="/chats" element={<EmptyChatStage />} />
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
                  <Loader2 className="size-6 animate-spin text-[#409CFF]" aria-hidden="true" />
                </div>
              }
            >
              <AssistantBrowserPage />
            </Suspense>
          }
        />
        <Route path="/schedules" element={<SchedulesListPane />} />
        <Route path="/schedule/editor" element={<ScheduleEditorPage />} />
        <Route path="/credits" element={<CreditsPage />} />
        <Route path="/profile" element={<ProfileListPane />} />
        <Route path="/settings" element={<ProfileListPane />} />
        <Route path="/security" element={<SecurityPage />} />
        <Route path="/mcp" element={<McpPage />} />
        <Route path="/server" element={<ServerConfigPage />} />
        <Route path="*" element={<EmptyChatStage />} />
      </Routes>
    </WorkbenchShell>
  );
}

function DesktopBridgeSync() {
  const navigate = useNavigate();

  useEffect(() => {
    const bridge = window.yukiDesktop;
    if (!bridge) return;
    document.documentElement.setAttribute('data-desktop-platform', bridge.platform);

    const offOAuth = bridge.onOAuthCallback((code) => {
      navigate(`/auth/oauth-callback?code=${encodeURIComponent(code)}`, { replace: true });
    });

    const offCmd = bridge.onCommand((cmd) => {
      switch (cmd) {
        case 'new-assistant':
          navigate('/assistant/new');
          break;
        case 'open-settings':
          navigate('/profile');
          break;
        case 'toggle-sidebar':
          window.dispatchEvent(new CustomEvent('yuki:toggle-sidebar'));
          break;
        case 'focus-search': {
          const input = document.querySelector<HTMLInputElement>('input[type="search"]');
          input?.focus();
          break;
        }
      }
    });

    return () => {
      offOAuth();
      offCmd();
    };
  }, [navigate]);

  return null;
}

export default function App() {
  useVisualViewportSync();
  const { user, loading } = useAuth();

  if (loading) {
    return (
      <main className="relative flex min-h-dvh items-center justify-center bg-(--bg)">
        <div className="yuki-window-drag absolute inset-x-0 top-0 h-13" aria-hidden="true" />
        <DesktopWindowControls />
        <Loader2 className="size-7 animate-spin text-(--accent)" aria-hidden="true" />
      </main>
    );
  }

  return (
    <>
      <DocumentTitleSync />
      <DesktopBridgeSync />
      <DesktopWindowControls />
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
    </>
  );
}
