import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router';
import { Toaster } from 'sonner';
import App from '@/App.tsx';
import { ErrorBoundary } from '@/components/ui/error-boundary.tsx';
import { AuthProvider } from '@/stores/auth-context.tsx';
import { I18nProvider } from '@/stores/i18n-context.tsx';
import { AppThemeProvider, useAppTheme } from '@/stores/theme-context.tsx';
import '@/index.css';

function ThemedToaster() {
  const { mode } = useAppTheme();
  return <Toaster theme={mode} position="top-center" richColors closeButton={false} />;
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <ErrorBoundary>
      <AppThemeProvider>
        <I18nProvider>
          <AuthProvider>
            <BrowserRouter>
              <App />
              <ThemedToaster />
            </BrowserRouter>
          </AuthProvider>
        </I18nProvider>
      </AppThemeProvider>
    </ErrorBoundary>
  </StrictMode>,
);
