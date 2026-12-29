import { useEffect, useState } from 'react'
import { Link, Outlet, useLocation, useNavigate } from 'react-router'
import {
  ChevronDown,
  Command,
  Eye,
  LogOut,
  Menu,
  PanelLeftClose,
  PanelLeftOpen,
  ShieldCheck,
} from 'lucide-react'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { AdminSecurityDrawer } from '@/components/layout/admin-security-drawer'
import { CommandPalette } from '@/components/layout/command-palette'
import { NAV_GROUPS, NAV_ITEMS, matchNavItem } from '@/components/layout/nav-items'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { Sheet, SheetContent, SheetHeader, SheetTitle } from '@/components/ui/sheet'
import { formatAdminRole } from '@/lib/formatters/labels'
import { cn } from '@/lib/utils'
import { useAuth } from '@/stores/auth-context'

export function AdminShell() {
  const location = useLocation()
  const navigate = useNavigate()
  const { identifier, admin, isReadOnly, updateAdminLocal, logout } = useAuth()

  const [sidebarOpen, setSidebarOpen] = useState(true)
  const [mobileNavOpen, setMobileNavOpen] = useState(false)
  const [commandOpen, setCommandOpen] = useState(false)
  const [securityOpen, setSecurityOpen] = useState(false)
  const [logoutOpen, setLogoutOpen] = useState(false)

  const currentNav = matchNavItem(location.pathname)
  const roleMeta = admin ? formatAdminRole(admin.role) : null

  useEffect(() => {
    document.title = `${currentNav.label} · Yuki 管理后台`
  }, [currentNav.label])

  const handleLogout = () => {
    setLogoutOpen(false)
    logout()
    navigate('/login', { replace: true })
  }

  const renderNavSections = (onNavigate?: () => void) => (
    <nav aria-label="主导航" className="flex-1 space-y-5 overflow-y-auto px-3 py-3">
      {NAV_GROUPS.map((group) => {
        const items = NAV_ITEMS.filter((item) => item.group === group)
        return (
          <div key={group} className="space-y-1">
            <div className="px-2.5 text-[11px] font-semibold tracking-wider text-muted-foreground uppercase">
              {group}
            </div>
            <ul className="space-y-0.5">
              {items.map((item) => {
                const Icon = item.icon
                const active =
                  item.path === '/'
                    ? location.pathname === '/'
                    : location.pathname.startsWith(item.path)
                return (
                  <li key={item.path}>
                    <Link
                      to={item.path}
                      aria-current={active ? 'page' : undefined}
                      onClick={onNavigate}
                      className={cn(
                        'flex min-h-[38px] items-center gap-2.5 rounded-[10px] px-2.5 py-1.5 text-[14px] transition-colors duration-150',
                        active
                          ? 'bg-(--fill-2) font-semibold text-(--accent-text)'
                          : 'font-normal text-foreground hover:bg-(--fill-2)/70',
                      )}
                    >
                      <Icon
                        className={cn(
                          'size-[17px] shrink-0',
                          active ? 'text-(--accent-text)' : 'text-(--accent)',
                        )}
                        strokeWidth={active ? 2 : 1.75}
                        aria-hidden="true"
                      />
                      <span className="truncate">{item.label}</span>
                    </Link>
                  </li>
                )
              })}
            </ul>
          </div>
        )
      })}
    </nav>
  )

  return (
    <div className="flex min-h-dvh w-full bg-(--bg-grouped) text-foreground">
      <a href="#main-content" className="skip-link">
        跳至主内容
      </a>

      {/* Desktop Liquid Glass Sidebar (>= 900px, collapsible per Apple HIG sidebars.md) */}
      <aside
        aria-label="侧边导航栏"
        className={cn(
          'apple-glass apple-hairline-r sticky top-0 hidden h-dvh shrink-0 flex-col transition-[width,opacity] duration-200 min-[900px]:flex',
          sidebarOpen ? 'w-[252px] opacity-100' : 'w-0 overflow-hidden border-r-0 opacity-0',
        )}
      >
        <div className="apple-hairline-b flex h-[52px] shrink-0 items-center gap-2.5 px-4">
          <Link to="/" className="flex items-center gap-2.5 rounded-[10px] py-1">
            <img src="/favicon.svg" alt="" className="size-7 shrink-0 rounded-[8px] shadow-xs" />
            <div className="min-w-0 leading-tight">
              <div className="truncate text-[14px] font-semibold tracking-tight text-foreground">
                Yuki
              </div>
              <div className="truncate text-[11px] text-muted-foreground">控制台</div>
            </div>
          </Link>
        </div>
        {renderNavSections()}
      </aside>

      {/* Main Column */}
      <div className="flex min-w-0 flex-1 flex-col">
        {/* Sticky Liquid Glass Toolbar (52px, Apple HIG toolbars.md) */}
        <header className="apple-glass apple-hairline-b sticky top-0 z-30 flex h-[52px] shrink-0 items-center justify-between gap-3 px-4">
          <div className="flex min-w-0 items-center gap-2">
            {/* Compact drawer trigger (< 900px) */}
            <Button
              type="button"
              variant="ghost"
              size="icon-sm"
              aria-label="打开导航菜单"
              className="min-[900px]:hidden"
              onClick={() => setMobileNavOpen(true)}
            >
              <Menu className="size-4" strokeWidth={1.75} />
            </Button>

            {/* Desktop sidebar toggle (>= 900px) */}
            <Button
              type="button"
              variant="ghost"
              size="icon-sm"
              aria-label={sidebarOpen ? '收起侧边栏' : '展开侧边栏'}
              aria-expanded={sidebarOpen}
              className="hidden min-[900px]:inline-flex"
              onClick={() => setSidebarOpen((v) => !v)}
            >
              {sidebarOpen ? (
                <PanelLeftClose className="size-4 text-muted-foreground" strokeWidth={1.75} />
              ) : (
                <PanelLeftOpen className="size-4 text-muted-foreground" strokeWidth={1.75} />
              )}
            </Button>

            <div className="flex min-w-0 items-center gap-1.5 text-[13px]">
              <span className="hidden truncate text-muted-foreground sm:inline">
                {currentNav.group}
              </span>
              <span className="hidden text-muted-foreground/60 sm:inline" aria-hidden="true">
                /
              </span>
              <span className="truncate font-semibold text-foreground">{currentNav.label}</span>
            </div>
          </div>

          {/* Trailing Toolbar Group: Command Search, Read-Only Pill, Account Menu */}
          <div className="flex items-center gap-2">
            {isReadOnly ? (
              <span
                role="status"
                className="inline-flex items-center gap-1.5 rounded-full bg-(--status-info-bg) px-2.5 py-1 text-xs font-medium text-(--status-info-fg)"
              >
                <Eye className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
                <span className="hidden sm:inline">只读审计</span>
              </span>
            ) : null}

            <Button
              type="button"
              variant="secondary"
              size="sm"
              aria-label="打开快速跳转命令面板"
              onClick={() => setCommandOpen(true)}
              className="gap-2 text-muted-foreground"
            >
              <Command className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
              <span className="hidden md:inline">快速跳转</span>
              <kbd className="hidden rounded-[5px] bg-card px-1.5 py-0.5 font-mono text-[10px] text-muted-foreground sm:inline">
                ⌘K
              </kbd>
            </Button>

            <DropdownMenu>
              <DropdownMenuTrigger
                render={
                  <Button
                    type="button"
                    variant="ghost"
                    size="sm"
                    aria-label="管理员账号菜单"
                    className="gap-2 px-2"
                  >
                    <span className="flex size-6 shrink-0 items-center justify-center rounded-full bg-(--accent-fill) text-[11px] font-semibold text-white">
                      {(admin?.displayName || identifier || 'A').slice(0, 1).toUpperCase()}
                    </span>
                    <span className="hidden max-w-32 truncate text-[13px] font-medium text-foreground sm:inline">
                      {admin?.displayName || roleMeta?.label || '管理员'}
                    </span>
                    <ChevronDown
                      className="size-3.5 text-muted-foreground"
                      strokeWidth={1.75}
                      aria-hidden="true"
                    />
                  </Button>
                }
              />
              <DropdownMenuContent align="end" className="w-56">
                <div className="px-2.5 py-2">
                  <div className="truncate text-[13px] font-semibold text-foreground">
                    {admin?.displayName || '管理员'}
                  </div>
                  <div className="truncate text-xs text-muted-foreground">
                    {identifier || '已登录会话'}
                    {roleMeta ? ` · ${roleMeta.label}` : ''}
                  </div>
                </div>
                <DropdownMenuSeparator />
                <DropdownMenuItem onClick={() => setSecurityOpen(true)}>
                  <ShieldCheck className="size-4" strokeWidth={1.75} />
                  <span>账号安全与会话</span>
                </DropdownMenuItem>
                <DropdownMenuSeparator />
                <DropdownMenuItem variant="destructive" onClick={() => setLogoutOpen(true)}>
                  <LogOut className="size-4" strokeWidth={1.75} />
                  <span>退出登录</span>
                </DropdownMenuItem>
              </DropdownMenuContent>
            </DropdownMenu>
          </div>
        </header>

        {/* Scrollable Content Canvas (Opaque layer) */}
        <main
          id="main-content"
          tabIndex={-1}
          className="flex-1 px-4 py-5 outline-none sm:px-6 sm:py-6"
        >
          <Outlet />
        </main>
      </div>

      {/* Compact Navigation Drawer (< 900px) */}
      <Sheet open={mobileNavOpen} onOpenChange={setMobileNavOpen}>
        <SheetContent side="left" className="w-72 p-0">
          <SheetHeader className="px-4 py-3.5">
            <SheetTitle className="flex items-center gap-2.5">
              <img src="/favicon.svg" alt="" className="size-6 rounded-[6px]" />
              <span>Yuki 控制台</span>
            </SheetTitle>
          </SheetHeader>
          {renderNavSections(() => setMobileNavOpen(false))}
        </SheetContent>
      </Sheet>

      <CommandPalette
        open={commandOpen}
        onOpenChange={setCommandOpen}
        onOpenSecurity={() => setSecurityOpen(true)}
      />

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
        description="退出后当前浏览器的管理员会话与本地缓存将被清除，再次访问需要重新登录。"
        confirmLabel="退出登录"
        onConfirm={handleLogout}
      />
    </div>
  )
}
