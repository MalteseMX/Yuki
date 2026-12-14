import { useState } from 'react'
import type { ReactNode } from 'react'
import { Link, Outlet, useLocation, useNavigate } from 'react-router'
import {
  Activity,
  Bot,
  ChevronUp,
  Cpu,
  FileSearch,
  LogOut,
  Monitor,
  Moon,
  PlayCircle,
  ShieldAlert,
  ShieldCheck,
  SlidersHorizontal,
  Sun,
  Users,
  Wallet,
  Webhook,
  Wrench,
} from 'lucide-react'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { AdminSecurityDrawer } from '@/components/layout/admin-security-drawer'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { Separator } from '@/components/ui/separator'
import {
  Sidebar,
  SidebarContent,
  SidebarFooter,
  SidebarGroup,
  SidebarGroupContent,
  SidebarGroupLabel,
  SidebarHeader,
  SidebarInset,
  SidebarMenu,
  SidebarMenuButton,
  SidebarMenuItem,
  SidebarProvider,
  SidebarRail,
  SidebarTrigger,
} from '@/components/ui/sidebar'
import { formatAdminRole } from '@/lib/formatters/labels'
import { useAuth } from '@/stores/auth-context'
import { useTheme } from '@/stores/theme-context'
import type { ThemeMode } from '@/stores/theme-context'

type NavGroup = '概览' | '账号与资产' | '助手与运行' | '安全与配置'

interface NavItem {
  path: string
  label: string
  group: NavGroup
  icon: ReactNode
}

const NAV_GROUPS: NavGroup[] = ['概览', '账号与资产', '助手与运行', '安全与配置']

const NAV_ITEMS: NavItem[] = [
  {
    path: '/',
    label: '运营总览',
    group: '概览',
    icon: <Activity />,
  },
  {
    path: '/users',
    label: '用户管理',
    group: '账号与资产',
    icon: <Users />,
  },
  {
    path: '/credits',
    label: '额度管理',
    group: '账号与资产',
    icon: <Wallet />,
  },
  {
    path: '/templates',
    label: '助手模板',
    group: '助手与运行',
    icon: <Bot />,
  },
  {
    path: '/runs',
    label: '运行记录',
    group: '助手与运行',
    icon: <PlayCircle />,
  },
  {
    path: '/tool-calls',
    label: '工具审核',
    group: '助手与运行',
    icon: <Wrench />,
  },
  {
    path: '/webhooks',
    label: '入站触发器',
    group: '助手与运行',
    icon: <Webhook />,
  },
  {
    path: '/providers',
    label: '模型与服务商',
    group: '安全与配置',
    icon: <Cpu />,
  },
  {
    path: '/settings',
    label: '系统参数',
    group: '安全与配置',
    icon: <SlidersHorizontal />,
  },
  {
    path: '/risk-policies',
    label: '风控策略',
    group: '安全与配置',
    icon: <ShieldAlert />,
  },
  {
    path: '/audit-logs',
    label: '安全审计',
    group: '安全与配置',
    icon: <FileSearch />,
  },
]

const THEME_LABELS: Record<ThemeMode, string> = {
  light: '浅色外观',
  dark: '深色外观',
  system: '跟随系统',
}

export function AdminShell() {
  const location = useLocation()
  const navigate = useNavigate()
  const { identifier, admin, updateAdminLocal, logout } = useAuth()
  const { theme, setTheme } = useTheme()
  const [logoutOpen, setLogoutOpen] = useState(false)
  const [securityOpen, setSecurityOpen] = useState(false)

  const currentNav =
    NAV_ITEMS.find((item) =>
      item.path === '/'
        ? location.pathname === '/'
        : location.pathname.startsWith(item.path),
    ) ?? NAV_ITEMS[0]

  const handleLogout = () => {
    setLogoutOpen(false)
    logout()
    navigate('/login', { replace: true })
  }

  return (
    <SidebarProvider>
      <Sidebar collapsible="icon" variant="inset">
        <SidebarHeader className="px-2 py-2.5">
          <SidebarMenu>
            <SidebarMenuItem>
              <SidebarMenuButton
                size="lg"
                render={<Link to="/" />}
                className="data-[state=open]:bg-sidebar-accent"
              >
                <img
                  src="/favicon.svg"
                  alt="Yuki"
                  className="size-8 shrink-0 rounded-xl shadow-xs"
                />
                <div className="grid flex-1 text-left text-sm leading-tight">
                  <span className="truncate font-semibold">Yuki</span>
                  <span className="truncate text-xs text-muted-foreground">管理后台</span>
                </div>
              </SidebarMenuButton>
            </SidebarMenuItem>
          </SidebarMenu>
        </SidebarHeader>

        <SidebarContent>
          {NAV_GROUPS.map((group) => {
            const items = NAV_ITEMS.filter((i) => i.group === group)
            return (
              <SidebarGroup key={group}>
                <SidebarGroupLabel>{group}</SidebarGroupLabel>
                <SidebarGroupContent>
                  <SidebarMenu>
                    {items.map((item) => {
                      const active =
                        item.path === '/'
                          ? location.pathname === '/'
                          : location.pathname.startsWith(item.path)
                      return (
                        <SidebarMenuItem key={item.path}>
                          <SidebarMenuButton
                            isActive={active}
                            tooltip={item.label}
                            render={<Link to={item.path} />}
                          >
                            {item.icon}
                            <span>{item.label}</span>
                          </SidebarMenuButton>
                        </SidebarMenuItem>
                      )
                    })}
                  </SidebarMenu>
                </SidebarGroupContent>
              </SidebarGroup>
            )
          })}
        </SidebarContent>

        <SidebarFooter>
          <SidebarMenu>
            <SidebarMenuItem>
              <DropdownMenu>
                <DropdownMenuTrigger
                  render={
                    <SidebarMenuButton size="lg" className="cursor-pointer">
                      <div className="flex size-8 shrink-0 items-center justify-center rounded-xl bg-primary/10 text-xs font-semibold text-primary">
                        {(identifier || 'A').slice(0, 1).toUpperCase()}
                      </div>
                      <div className="grid flex-1 text-left text-sm leading-tight">
                        <span className="truncate font-medium">
                          {admin?.displayName || (admin ? formatAdminRole(admin.role).label : '管理员')}
                        </span>
                        <span className="truncate text-xs text-muted-foreground">
                          {identifier || '已登录会话'}
                        </span>
                      </div>
                      <ChevronUp className="ml-auto size-4 text-muted-foreground" />
                    </SidebarMenuButton>
                  }
                />
                <DropdownMenuContent side="top" align="start" className="w-52">
                  <DropdownMenuItem className="cursor-pointer" onClick={() => setSecurityOpen(true)}>
                    <ShieldCheck />
                    <span>账号安全</span>
                  </DropdownMenuItem>
                  <DropdownMenuSeparator />
                  <DropdownMenuItem className="cursor-pointer" onClick={() => setTheme('light')}>
                    <Sun />
                    <span>浅色外观</span>
                    {theme === 'light' ? <span className="ml-auto text-xs text-primary">当前</span> : null}
                  </DropdownMenuItem>
                  <DropdownMenuItem className="cursor-pointer" onClick={() => setTheme('dark')}>
                    <Moon />
                    <span>深色外观</span>
                    {theme === 'dark' ? <span className="ml-auto text-xs text-primary">当前</span> : null}
                  </DropdownMenuItem>
                  <DropdownMenuItem className="cursor-pointer" onClick={() => setTheme('system')}>
                    <Monitor />
                    <span>跟随系统</span>
                    {theme === 'system' ? <span className="ml-auto text-xs text-primary">当前</span> : null}
                  </DropdownMenuItem>
                  <DropdownMenuSeparator />
                  <DropdownMenuItem
                    variant="destructive"
                    className="cursor-pointer"
                    onClick={() => setLogoutOpen(true)}
                  >
                    <LogOut />
                    <span>退出登录</span>
                  </DropdownMenuItem>
                </DropdownMenuContent>
              </DropdownMenu>
            </SidebarMenuItem>
          </SidebarMenu>
        </SidebarFooter>
        <SidebarRail />
      </Sidebar>

      <SidebarInset>
        <header className="flex h-14 shrink-0 items-center justify-between gap-2 border-b border-border/60 px-4">
          <div className="flex items-center gap-2">
            <SidebarTrigger className="-ml-1" />
            <Separator orientation="vertical" className="mr-1 h-4" />
            <span className="text-xs text-muted-foreground">{currentNav.group}</span>
            <span className="text-xs text-muted-foreground">/</span>
            <h1 className="text-sm font-medium text-foreground">{currentNav.label}</h1>
          </div>

          <div className="flex items-center gap-1.5">
            <Button
              type="button"
              variant="ghost"
              size="sm"
              className="text-xs text-muted-foreground"
              onClick={() =>
                setTheme(theme === 'light' ? 'dark' : theme === 'dark' ? 'system' : 'light')
              }
            >
              {theme === 'dark' ? (
                <Moon className="size-3.5" />
              ) : theme === 'light' ? (
                <Sun className="size-3.5" />
              ) : (
                <Monitor className="size-3.5" />
              )}
              <span className="hidden sm:inline">{THEME_LABELS[theme]}</span>
            </Button>
          </div>
        </header>

        <main className="flex-1 overflow-auto p-4 sm:p-6">
          <Outlet />
        </main>
      </SidebarInset>

      <AdminSecurityDrawer
        open={securityOpen}
        onOpenChange={setSecurityOpen}
        admin={admin}
        onAdminUpdated={updateAdminLocal}
      />

      <ConfirmDialog
        open={logoutOpen}
        onOpenChange={setLogoutOpen}
        title="退出管理后台"
        description="退出后当前浏览器的管理员会话将被清除，再次访问需要重新验证登录。"
        confirmLabel="退出登录"
        onConfirm={handleLogout}
      />
    </SidebarProvider>
  )
}
