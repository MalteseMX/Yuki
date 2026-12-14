import { Suspense, lazy } from 'react'
import type { ReactNode } from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { BrowserRouter, Navigate, Route, Routes } from 'react-router'
import { AdminShell } from '@/components/layout/admin-shell'
import { Skeleton } from '@/components/ui/skeleton'
import { Toaster } from '@/components/ui/sonner'
import { TooltipProvider } from '@/components/ui/tooltip'
import { LoginPage } from '@/features/auth/login-page'
import { AuthProvider, useAuth } from '@/stores/auth-context'
import { ThemeProvider, useTheme } from '@/stores/theme-context'

const OverviewPage = lazy(() =>
  import('@/features/overview/overview-page').then((m) => ({ default: m.OverviewPage })),
)
const UsersPage = lazy(() =>
  import('@/features/users/users-page').then((m) => ({ default: m.UsersPage })),
)
const CreditsPage = lazy(() =>
  import('@/features/credits/credits-page').then((m) => ({ default: m.CreditsPage })),
)
const TemplatesPage = lazy(() =>
  import('@/features/templates/templates-page').then((m) => ({ default: m.TemplatesPage })),
)
const RunsPage = lazy(() =>
  import('@/features/runs/runs-page').then((m) => ({ default: m.RunsPage })),
)
const ToolCallsPage = lazy(() =>
  import('@/features/tool-calls/tool-calls-page').then((m) => ({ default: m.ToolCallsPage })),
)
const WebhooksPage = lazy(() =>
  import('@/features/webhooks/webhooks-page').then((m) => ({ default: m.WebhooksPage })),
)
const ProvidersPage = lazy(() =>
  import('@/features/providers/providers-page').then((m) => ({ default: m.ProvidersPage })),
)
const SettingsPage = lazy(() =>
  import('@/features/settings/settings-page').then((m) => ({ default: m.SettingsPage })),
)
const RiskPoliciesPage = lazy(() =>
  import('@/features/risk-policies/risk-policies-page').then((m) => ({
    default: m.RiskPoliciesPage,
  })),
)
const AuditLogsPage = lazy(() =>
  import('@/features/audit-logs/audit-logs-page').then((m) => ({ default: m.AuditLogsPage })),
)

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: 1,
      refetchOnWindowFocus: false,
    },
  },
})

function PageFallback() {
  return (
    <div className="mx-auto max-w-7xl space-y-4">
      <Skeleton className="h-8 w-40 rounded-xl" />
      <Skeleton className="h-64 w-full rounded-2xl" />
    </div>
  )
}

function RequireAdmin({ children }: { children: ReactNode }) {
  const { isAuthenticated } = useAuth()
  if (!isAuthenticated) {
    return <Navigate to="/login" replace />
  }
  return <>{children}</>
}

function GuestOnly({ children }: { children: ReactNode }) {
  const { isAuthenticated } = useAuth()
  if (isAuthenticated) {
    return <Navigate to="/" replace />
  }
  return <>{children}</>
}

function AdminAppContent() {
  const { resolvedTheme } = useTheme()
  return (
    <>
      <BrowserRouter>
        <Routes>
          <Route
            path="/login"
            element={
              <GuestOnly>
                <LoginPage />
              </GuestOnly>
            }
          />
          <Route
            element={
              <RequireAdmin>
                <AdminShell />
              </RequireAdmin>
            }
          >
            <Route
              path="/"
              element={
                <Suspense fallback={<PageFallback />}>
                  <OverviewPage />
                </Suspense>
              }
            />
            <Route
              path="/users"
              element={
                <Suspense fallback={<PageFallback />}>
                  <UsersPage />
                </Suspense>
              }
            />
            <Route
              path="/credits"
              element={
                <Suspense fallback={<PageFallback />}>
                  <CreditsPage />
                </Suspense>
              }
            />
            <Route
              path="/templates"
              element={
                <Suspense fallback={<PageFallback />}>
                  <TemplatesPage />
                </Suspense>
              }
            />
            <Route
              path="/runs"
              element={
                <Suspense fallback={<PageFallback />}>
                  <RunsPage />
                </Suspense>
              }
            />
            <Route
              path="/tool-calls"
              element={
                <Suspense fallback={<PageFallback />}>
                  <ToolCallsPage />
                </Suspense>
              }
            />
            <Route
              path="/webhooks"
              element={
                <Suspense fallback={<PageFallback />}>
                  <WebhooksPage />
                </Suspense>
              }
            />
            <Route
              path="/providers"
              element={
                <Suspense fallback={<PageFallback />}>
                  <ProvidersPage />
                </Suspense>
              }
            />
            <Route
              path="/settings"
              element={
                <Suspense fallback={<PageFallback />}>
                  <SettingsPage />
                </Suspense>
              }
            />
            <Route
              path="/risk-policies"
              element={
                <Suspense fallback={<PageFallback />}>
                  <RiskPoliciesPage />
                </Suspense>
              }
            />
            <Route
              path="/audit-logs"
              element={
                <Suspense fallback={<PageFallback />}>
                  <AuditLogsPage />
                </Suspense>
              }
            />
          </Route>
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </BrowserRouter>
      <Toaster theme={resolvedTheme} richColors position="top-right" />
    </>
  )
}

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <ThemeProvider>
        <AuthProvider>
          <TooltipProvider>
            <AdminAppContent />
          </TooltipProvider>
        </AuthProvider>
      </ThemeProvider>
    </QueryClientProvider>
  )
}

export default App
