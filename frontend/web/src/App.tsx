import { CalendarClock, Loader2, MessageSquarePlus, Plug, Shield, Wallet } from 'lucide-react';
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
import { ForgotPasswordPage } from '@/features/auth/forgot-password-page.tsx';
import { OAuthCallbackPage } from '@/features/auth/oauth-callback-page.tsx';
import { OnboardingPage } from '@/features/auth/onboarding-page.tsx';
import { RegisterPage } from '@/features/auth/register-page.tsx';
import { TurnstileChallengePage } from '@/features/auth/turnstile-challenge-page.tsx';
import { ChatRoomPage } from '@/features/chats/chat-room-page.tsx';
import { ChatsListPane } from '@/features/chats/chats-list-pane.tsx';
import { CreditsPage } from '@/features/profile/credits-page.tsx';
import { McpPage } from '@/features/profile/mcp-page.tsx';
import { ProfileListPane } from '@/features/profile/profile-list-pane.tsx';
import { SecurityPage } from '@/features/profile/security-page.tsx';
import { ScheduleEditorPage } from '@/features/schedules/schedule-editor-page.tsx';
import { SchedulesListPane } from '@/features/schedules/schedules-list-pane.tsx';
import { useVisualViewportSync } from '@/hooks/use-visual-viewport.ts';
import { AdaptiveSplitShell } from '@/layouts/adaptive-shell.tsx';
import { resolveActiveTab, type MainTabKey } from '@/layouts/shell-utils.ts';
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

function EmptyDetailStage({ activeTab }: { activeTab: MainTabKey }) {
  const { t } = useAppTranslation();
  const navigate = useNavigate();
  const { assistants } = useChatAssistants();
  const activeAssistants = assistants.filter((a) => !a.archived);

  if (activeTab === 'schedules') {
    const hasAssistants = activeAssistants.length > 0;
    return (
      <div className="relative flex h-full flex-col items-center justify-center gap-3 px-6 text-center select-none">
        <div className="yuki-window-drag absolute inset-x-0 top-0 h-13" aria-hidden="true" />
        <span className="flex size-14 items-center justify-center rounded-2xl bg-(--status-warning-bg) text-(--status-warning-fg)">
          <CalendarClock className="size-6" />
        </span>
        <h1 className="m-0 text-[16px] font-semibold text-foreground">{t('tabs.schedules')}</h1>
        <p className="max-w-xs text-[13px] text-muted-foreground">
          {hasAssistants ? t('schedule.empty') : t('assistant.createRequired')}
        </p>
        <Button
          type="button"
          className="mt-1"
          onClick={() =>
            navigate(
              hasAssistants
                ? `/schedule/editor?assistantId=${activeAssistants[0].id}`
                : '/assistant/new',
            )
          }
        >
          {hasAssistants ? t('schedule.new') : t('assistant.create')}
        </Button>
      </div>
    );
  }

  if (activeTab === 'profile') {
    const quickLinks = [
      {
        icon: Wallet,
        tone: 'bg-(--status-success-bg) text-(--status-success-fg)',
        label: t('credits.title'),
        path: '/credits',
      },
      {
        icon: Plug,
        tone: 'bg-(--purple-soft) text-(--purple)',
        label: t('profile.customMcp'),
        path: '/mcp',
      },
      {
        icon: Shield,
        tone: 'bg-(--accent-soft) text-(--accent)',
        label: t('security.title'),
        path: '/security',
      },
    ];

    return (
      <div className="relative flex h-full flex-col items-center justify-center gap-5 px-6 select-none">
        <div className="yuki-window-drag absolute inset-x-0 top-0 h-13" aria-hidden="true" />
        <div className="flex flex-col items-center gap-2 text-center">
          <img
            src="/icon.png"
            alt="Yuki"
            className="size-13 rounded-2xl object-cover opacity-90 shadow-xs"
          />
          <h1 className="m-0 text-[16px] font-semibold text-foreground">{t('tabs.profile')}</h1>
        </div>
        <div className="grid w-full max-w-md grid-cols-1 gap-2.5 sm:grid-cols-3">
          {quickLinks.map((item) => {
            const Icon = item.icon;
            return (
              <button
                key={item.path}
                type="button"
                onClick={() => navigate(item.path)}
                className="flex items-center gap-2.5 rounded-2xl border-0 bg-(--bg-cell) px-3.5 py-3 text-left shadow-(--shadow-control) transition-colors hover:bg-(--fill-1)"
              >
                <span
                  className={`flex size-8 shrink-0 items-center justify-center rounded-xl ${item.tone}`}
                >
                  <Icon className="size-4" />
                </span>
                <span className="truncate text-[13px] font-medium text-foreground">
                  {item.label}
                </span>
              </button>
            );
          })}
        </div>
      </div>
    );
  }

  return (
    <div className="relative flex h-full flex-col items-center justify-center gap-3 px-6 text-center select-none">
      <div className="yuki-window-drag absolute inset-x-0 top-0 h-13" aria-hidden="true" />
      <img
        src="/icon.png"
        alt="Yuki"
        className="size-14 rounded-2xl object-cover opacity-90 shadow-xs"
      />
      <h1 className="m-0 text-[15.5px] font-semibold text-foreground">
        {activeAssistants.length === 0 ? t('chats.empty') : t('chat.start')}
      </h1>
      {activeAssistants.length === 0 ? (
        <Button type="button" className="mt-1" onClick={() => navigate('/assistant/new')}>
          <MessageSquarePlus className="size-4" />
          {t('chats.createFirst')}
        </Button>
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
      <main className="relative flex min-h-dvh items-center justify-center bg-(--bg-grouped)">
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
        <Route path="/auth/challenge" element={<TurnstileChallengePage />} />
        {!user ? (
          <>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/register" element={<RegisterPage />} />
            <Route path="/forgot-password" element={<ForgotPasswordPage />} />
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
