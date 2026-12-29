import { Suspense, lazy } from 'react'
import type { ReactNode } from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { Navigate, RouterProvider, createBrowserRouter } from 'react-router'
import { ErrorBoundary } from '@/components/common/error-boundary'
import { AdminShell } from '@/components/layout/admin-shell'
import { Skeleton } from '@/components/ui/skeleton'
import { Toaster } from '@/components/ui/sonner'
import { TooltipProvider } from '@/components/ui/tooltip'
import { LoginPage } from '@/features/auth/login-page'
import { AuthProvider, useAuth } from '@/stores/auth-context'
import { ColorSchemeProvider, useColorScheme } from '@/stores/color-scheme-context'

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
      <Skeleton className="h-8 w-44 rounded-[12px]" />
      <Skeleton className="h-64 w-full rounded-[16px]" />
    </div>
  )
}

function LazyRoute({ children }: { children: ReactNode }) {
  return (
    <ErrorBoundary>
      <Suspense fallback={<PageFallback />}>{children}</Suspense>
    </ErrorBoundary>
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

const router = createBrowserRouter([
  {
    path: '/login',
    element: (
      <GuestOnly>
        <LoginPage />
      </GuestOnly>
    ),
  },
  {
    element: (
      <RequireAdmin>
        <AdminShell />
      </RequireAdmin>
    ),
    children: [
      { path: '/', element: <LazyRoute><OverviewPage /></LazyRoute> },
      { path: '/users', element: <LazyRoute><UsersPage /></LazyRoute> },
      { path: '/credits', element: <LazyRoute><CreditsPage /></LazyRoute> },
      { path: '/templates', element: <LazyRoute><TemplatesPage /></LazyRoute> },
      { path: '/runs', element: <LazyRoute><RunsPage /></LazyRoute> },
      { path: '/tool-calls', element: <LazyRoute><ToolCallsPage /></LazyRoute> },
      { path: '/webhooks', element: <LazyRoute><WebhooksPage /></LazyRoute> },
      { path: '/providers', element: <LazyRoute><ProvidersPage /></LazyRoute> },
      { path: '/settings', element: <LazyRoute><SettingsPage /></LazyRoute> },
      { path: '/risk-policies', element: <LazyRoute><RiskPoliciesPage /></LazyRoute> },
      { path: '/audit-logs', element: <LazyRoute><AuditLogsPage /></LazyRoute> },
    ],
  },
  { path: '*', element: <Navigate to="/" replace /> },
])

function ThemedToaster() {
  const { preference } = useColorScheme()
  return <Toaster theme={preference} richColors position="top-right" />
}

export function App() {
  return (
    <ErrorBoundary>
      <ColorSchemeProvider>
        <QueryClientProvider client={queryClient}>
          <AuthProvider>
            <TooltipProvider>
              <RouterProvider router={router} />
              <ThemedToaster />
            </TooltipProvider>
          </AuthProvider>
        </QueryClientProvider>
      </ColorSchemeProvider>
    </ErrorBoundary>
  )
}

export default App
