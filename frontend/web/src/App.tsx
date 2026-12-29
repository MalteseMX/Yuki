import { Radii, type AppIconName } from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { lazy, Suspense, useEffect } from 'react';
import { Navigate, Route, Routes, useLocation, useNavigate } from 'react-router';
import type { MainTabKey } from '@/components/glass/dock-constants.ts';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { DesktopWindowControls } from '@/components/ui/window-controls.tsx';
import { useVisualViewportSync } from '@/hooks/use-visual-viewport.ts';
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
import { AdaptiveSplitShell } from '@/layouts/adaptive-shell.tsx';
import { resolveActiveTab } from '@/layouts/shell-utils.ts';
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
    else if (pathname.endsWith('/schedules') || pathname.startsWith('/schedules')) section = t('tabs.schedules');
    else if (pathname.startsWith('/assistant/')) section = t('assistant.details');
    else if (pathname.startsWith('/schedule/editor')) section = t('schedule.title');
    else if (pathname.startsWith('/credits')) section = t('credits.title');
    else if (pathname.startsWith('/mcp')) section = t('mcp.extensions');
    else if (pathname.startsWith('/security')) section = t('security.title');
    else if (pathname.startsWith('/profile')) section = t('tabs.profile');
    else section = t('tabs.messages');

    document.title = section ? `${section} · Yuki` : 'Yuki';
  }, [pathname, t]);

  return null;
}

function EmptyDetailStage({ activeTab }: { activeTab: MainTabKey }) {
  const { t } = useAppTranslation();
  const navigate = useNavigate();
  const { assistants } = useChatAssistants();
  const activeAssistants = assistants.filter((a) => !a.archived);

  if (activeTab === 'schedules') {
    const hasAssistants = activeAssistants.length > 0;
    return (
      <div className="relative flex h-full flex-col items-center justify-center gap-3 px-6 text-center select-none">
        <div className="yuki-window-drag absolute inset-x-0 top-0 h-[48px]" aria-hidden="true" />
        <div
          className="flex size-[60px] items-center justify-center rounded-full"
          style={{ backgroundColor: 'var(--warning-soft)' }}
        >
          <AppIcon name="clock" size={28} color="var(--warning)" />
        </div>
        <h1 className="m-0 text-[15.5px] font-bold text-[var(--text-primary)]">
          {t('tabs.schedules')}
        </h1>
        <p className="max-w-[320px] text-[13px] text-[var(--text-secondary)]">
          {hasAssistants ? t('schedule.empty') : t('assistant.createRequired')}
        </p>
        <button
          type="button"
          onClick={() =>
            navigate(
              hasAssistants
                ? `/schedule/editor?assistantId=${activeAssistants[0].id}`
                : '/assistant/new',
            )
          }
          className="yuki-pressable mt-1 flex h-[40px] items-center justify-center border-0 px-5 text-[13px] font-semibold text-white"
          style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
        >
          {hasAssistants ? t('schedule.new') : t('assistant.create')}
        </button>
      </div>
    );
  }

  if (activeTab === 'profile') {
    const quickLinks: readonly {
      icon: AppIconName;
      color: string;
      label: string;
      path: string;
    }[] = [
      { icon: 'wallet', color: 'var(--success-fill)', label: t('credits.title'), path: '/credits' },
      { icon: 'extension', color: 'var(--purple-fill)', label: t('profile.customMcp'), path: '/mcp' },
      { icon: 'lock', color: 'var(--accent-fill)', label: t('security.title'), path: '/security' },
      { icon: 'globe', color: 'var(--warning-fill)', label: t('auth.serverAddress'), path: '/server' },
    ];

    return (
      <div className="relative flex h-full flex-col items-center justify-center gap-5 px-6 select-none">
        <div className="yuki-window-drag absolute inset-x-0 top-0 h-[48px]" aria-hidden="true" />
        <div className="flex flex-col items-center gap-2 text-center">
          <img src="/icon.png" alt="Yuki" className="size-[56px] rounded-[16px] opacity-90" />
          <h1 className="m-0 text-[15.5px] font-bold text-[var(--text-primary)]">
            {t('tabs.profile')}
          </h1>
        </div>
        <div className="grid w-full max-w-[380px] grid-cols-2 gap-2.5">
          {quickLinks.map((item) => (
            <button
              key={item.path}
              type="button"
              onClick={() => navigate(item.path)}
              className="yuki-pressable flex items-center gap-2.5 border-0 bg-[var(--card-surface)] px-3.5 py-3 text-left transition-colors hover:bg-[var(--fill-secondary)]"
              style={{ borderRadius: 16 }}
            >
              <span
                className="flex size-[30px] shrink-0 items-center justify-center rounded-[9px]"
                style={{ backgroundColor: item.color }}
              >
                <AppIcon name={item.icon} size={16} color="#FFFFFF" />
              </span>
              <span className="truncate text-[13px] font-semibold text-[var(--text-primary)]">
                {item.label}
              </span>
            </button>
          ))}
        </div>
      </div>
    );
  }

  return (
    <div className="relative flex h-full flex-col items-center justify-center gap-3 px-6 text-center select-none">
      <div className="yuki-window-drag absolute inset-x-0 top-0 h-[48px]" aria-hidden="true" />
      <img src="/icon.png" alt="Yuki" className="size-[64px] rounded-[18px] opacity-85" />
      <h1 className="m-0 text-[15px] font-semibold text-[var(--text-primary)]">
        {activeAssistants.length === 0 ? t('chats.empty') : t('chat.start')}
      </h1>
      {activeAssistants.length === 0 ? (
        <button
          type="button"
          onClick={() => navigate('/assistant/new')}
          className="yuki-pressable mt-1 flex h-[40px] items-center justify-center border-0 px-5 text-[13px] font-semibold text-white"
          style={{ borderRadius: Radii.control, backgroundColor: 'var(--accent-fill)' }}
        >
          {t('chats.createFirst')}
        </button>
      ) : null}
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
                <Loader2 className="size-6 animate-spin text-[#409CFF]" aria-hidden="true" />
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
      <Route path="*" element={<EmptyDetailStage activeTab={activeTab} />} />
    </Routes>
  );

  return <AdaptiveSplitShell primaryPane={primaryPane} detailPane={detailPane} />;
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
      <main className="relative flex min-h-dvh items-center justify-center bg-[var(--canvas-base)]">
        <div className="yuki-window-drag absolute inset-x-0 top-0 h-[48px]" aria-hidden="true" />
        <DesktopWindowControls />
        <Loader2 className="size-7 animate-spin text-[var(--accent)]" aria-hidden="true" />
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
