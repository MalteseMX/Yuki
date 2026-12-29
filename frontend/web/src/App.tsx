import { Loader2 } from 'lucide-react';
import { Navigate, Route, Routes } from 'react-router';
import { LoginPage } from '@/features/auth/login-page.tsx';
import { OAuthCallbackPage } from '@/features/auth/oauth-callback-page.tsx';
import { OnboardingPage } from '@/features/auth/onboarding-page.tsx';
import { RegisterPage } from '@/features/auth/register-page.tsx';
import { ServerConfigPage } from '@/features/auth/server-page.tsx';
import { useAuth } from '@/stores/auth-context.tsx';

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
      <Route path="/server" element={<ServerConfigPage />} />
      <Route path="/auth/oauth-callback" element={<OAuthCallbackPage />} />
      {!user ? (
        <>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route path="*" element={<Navigate to="/login" replace />} />
        </>
      ) : (
        <>
          <Route path="/onboarding" element={<OnboardingPage />} />
          <Route
            path="*"
            element={
              user.settings?.onboardingCompleted === false ? (
                <Navigate to="/onboarding" replace />
              ) : (
                <Navigate to="/onboarding" replace />
              )
            }
          />
        </>
      )}
    </Routes>
  );
}
