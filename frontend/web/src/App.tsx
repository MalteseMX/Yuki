import { Loader2 } from 'lucide-react';
import { Navigate, Route, Routes, useLocation } from 'react-router';
import { LoginPage } from '@/features/auth/login-page.tsx';
import { OAuthCallbackPage } from '@/features/auth/oauth-callback-page.tsx';
import { OnboardingPage } from '@/features/auth/onboarding-page.tsx';
import { RegisterPage } from '@/features/auth/register-page.tsx';
import { ServerConfigPage } from '@/features/auth/server-page.tsx';
import { ChatRoomPage } from '@/features/chats/chat-room-page.tsx';
import { ChatsListPane } from '@/features/chats/chats-list-pane.tsx';
import { AdaptiveSplitShell } from '@/layouts/adaptive-shell.tsx';
import { useAuth } from '@/stores/auth-context.tsx';
import { ChatProvider } from '@/stores/chat-context.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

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

  const primaryPane = <ChatsListPane />;

  const detailPane = (
    <Routes>
      <Route path="/chat/:id" element={<ChatRoomPage />} />
      <Route path="/server" element={<ServerConfigPage />} />
      <Route path="*" element={<EmptyDetailStage />} />
    </Routes>
  );

  if (pathname === '/onboarding') {
    return <OnboardingPage />;
  }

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
