import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router';
import { initDesktopBridge } from '@/adapters/desktop-bridge.ts';
import App from '@/App.tsx';
import { ErrorBoundary } from '@/components/ui/error-boundary.tsx';
import { ThemedToaster } from '@/components/ui/themed-toaster.tsx';
import { TooltipProvider } from '@/components/ui/tooltip.tsx';
import { AuthProvider } from '@/stores/auth-context.tsx';
import { I18nProvider } from '@/stores/i18n-context.tsx';
import { AppThemeProvider } from '@/stores/theme-context.tsx';
import '@/index.css';

async function bootstrap() {
  await initDesktopBridge();

  createRoot(document.getElementById('root')!).render(
    <StrictMode>
      <ErrorBoundary>
        <AppThemeProvider>
          <I18nProvider>
            <AuthProvider>
              <TooltipProvider delay={300}>
                <BrowserRouter>
                  <App />
                  <ThemedToaster />
                </BrowserRouter>
              </TooltipProvider>
            </AuthProvider>
          </I18nProvider>
        </AppThemeProvider>
      </ErrorBoundary>
    </StrictMode>,
  );
}

void bootstrap();
