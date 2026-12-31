import { useEffect, useState } from 'react'
import { Link, Outlet, useLocation, useNavigate } from 'react-router'
import {
  Check,
  ChevronDown,
  Command,
  Eye,
  LogOut,
  Menu,
  Monitor,
  Moon,
  PanelLeftClose,
  PanelLeftOpen,
  ShieldCheck,
  Sun,
} from 'lucide-react'
import { ConfirmDialog } from '@/components/common/confirm-dialog'
import { AdminSecurityDrawer } from '@/components/layout/admin-security-drawer'
import { CommandPalette } from '@/components/layout/command-palette'
import { NAV_GROUPS, NAV_ITEMS, matchNavItem } from '@/components/layout/nav-items'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { Sheet, SheetContent, SheetHeader, SheetTitle } from '@/components/ui/sheet'
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip'
import { formatAdminRole } from '@/lib/formatters/labels'
import { cn } from '@/lib/utils'
import { useAuth } from '@/stores/auth-context'
import { useColorScheme } from '@/stores/color-scheme-context'

const SIDEBAR_STORAGE_KEY = 'yuki.admin.sidebar.collapsed'

function readInitialCollapsed(): boolean {
  try {
    return window.localStorage.getItem(SIDEBAR_STORAGE_KEY) === '1'
  } catch {
    return false
  }
}

export function AdminShell() {
  const location = useLocation()
  const navigate = useNavigate()
  const { identifier, admin, isReadOnly, updateAdminLocal, logout } = useAuth()
  const { preference, systemScheme, resolvedScheme, setPreference, toggleScheme } =
    useColorScheme()

  const [sidebarCollapsed, setSidebarCollapsed] = useState<boolean>(readInitialCollapsed)
  const [mobileNavOpen, setMobileNavOpen] = useState(false)
  const [commandOpen, setCommandOpen] = useState(false)
  const [securityOpen, setSecurityOpen] = useState(false)
  const [logoutOpen, setLogoutOpen] = useState(false)
  const [scrolled, setScrolled] = useState(false)

  const currentNav = matchNavItem(location.pathname)
  const roleMeta = admin ? formatAdminRole(admin.role) : null

  useEffect(() => {
    document.title = `${currentNav.label} · Yuki 管理后台`
  }, [currentNav.label])

  // Apple scroll-edge effect: toolbar stays borderless & transparent at rest,
  // transitions to Liquid Glass + compact title only once the user scrolls past the page heading.
  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 28)
    onScroll()
    window.addEventListener('scroll', onScroll, { passive: true })
    return () => window.removeEventListener('scroll', onScroll)
  }, [])

  const toggleSidebar = () => {
    setSidebarCollapsed((prev) => {
      const next = !prev
      try {
        window.localStorage.setItem(SIDEBAR_STORAGE_KEY, next ? '1' : '0')
      } catch {
        // Ignore storage errors in private browsing mode.
      }
      return next
    })
  }

  const handleLogout = () => {
    setLogoutOpen(false)
    logout()
    navigate('/login', { replace: true })
  }

  const renderNavSections = (options?: { collapsed?: boolean; onNavigate?: () => void }) => {
    const collapsed = options?.collapsed ?? false
    const onNavigate = options?.onNavigate

    return (
      <nav
        aria-label="主导航"
        className={cn(
          'flex-1 overflow-y-auto pt-2 pb-6',
          collapsed ? 'space-y-2 px-2' : 'space-y-5 px-3.5',
        )}
      >
        {NAV_GROUPS.map((group, groupIdx) => {
          const items = NAV_ITEMS.filter((item) => item.group === group)
          return (
            <div key={group} className="space-y-1">
              {collapsed ? (
                groupIdx > 0 ? (
                  <div
                    className="mx-auto my-2 h-px w-6 bg-(--separator)"
                    aria-hidden="true"
                  />
                ) : null
              ) : (
                <div className="px-3 text-[11px] font-semibold tracking-wider text-muted-foreground/85 uppercase">
                  {group}
                </div>
              )}
              <ul className="space-y-0.5">
                {items.map((item) => {
                  const Icon = item.icon
                  const active =
                    item.path === '/'
                      ? location.pathname === '/'
                      : location.pathname.startsWith(item.path)

                  if (collapsed) {
                    return (
                      <li key={item.path} className="flex justify-center">
                        <Tooltip>
                          <TooltipTrigger
                            render={
                              <Link
                                to={item.path}
                                aria-label={item.label}
                                aria-current={active ? 'page' : undefined}
                                onClick={onNavigate}
                                className={cn(
                                  'flex size-10 items-center justify-center rounded-[10px] transition-all duration-150',
                                  active
                                    ? 'bg-card text-(--accent-text) shadow-(--shadow-control)'
                                    : 'text-foreground/80 hover:bg-(--fill-2) hover:text-foreground',
                                )}
                              />
                            }
                          >
                            <Icon
                              className={cn(
                                'size-[18px] shrink-0',
                                active ? 'text-(--accent-text)' : 'text-(--accent)',
                              )}
                              strokeWidth={active ? 2 : 1.75}
                              aria-hidden="true"
                            />
                          </TooltipTrigger>
                          <TooltipContent side="right" sideOffset={10}>
                            {item.label}
                          </TooltipContent>
                        </Tooltip>
                      </li>
                    )
                  }

                  return (
                    <li key={item.path}>
                      <Link
                        to={item.path}
                        aria-current={active ? 'page' : undefined}
                        onClick={onNavigate}
                        className={cn(
                          'flex min-h-[38px] items-center gap-2.5 rounded-[10px] px-3 py-1.5 text-[14px] transition-all duration-150',
                          active
                            ? 'bg-card font-semibold text-(--accent-text) shadow-(--shadow-control)'
                            : 'font-normal text-foreground/85 hover:bg-(--fill-2) hover:text-foreground',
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
  }

  return (
    <div className="flex min-h-dvh w-full overflow-x-clip bg-(--bg-grouped) text-foreground">
      <a href="#main-content" className="skip-link">
        跳至主内容
      </a>

      {/* Borderless macOS Sidebar (>= 900px): collapses cleanly to a 68px Icon Rail instead of disappearing */}
      <aside
        aria-label="侧边导航栏"
        className={cn(
          'sticky top-0 hidden h-dvh shrink-0 flex-col bg-(--bg-sidebar) transition-[width] duration-200 min-[900px]:flex',
          sidebarCollapsed ? 'w-[68px]' : 'w-[248px]',
        )}
      >
        <div className="flex h-[56px] shrink-0 items-center px-4">
          {sidebarCollapsed ? (
            <Tooltip>
              <TooltipTrigger
                render={
                  <Link
                    to="/"
                    aria-label="Yuki 管理后台"
                    className="flex size-9 shrink-0 items-center justify-center rounded-[10px] transition-opacity hover:opacity-90"
                  />
                }
              >
                <img src="/favicon.svg" alt="" className="size-9 shrink-0 rounded-[10px] shadow-xs" />
              </TooltipTrigger>
              <TooltipContent side="right" sideOffset={10}>
                Yuki 管理后台
              </TooltipContent>
            </Tooltip>
          ) : (
            <Link to="/" className="flex items-center gap-2.5 rounded-[10px] py-1">
              <img src="/favicon.svg" alt="" className="size-9 shrink-0 rounded-[10px] shadow-xs" />
              <div className="min-w-0 leading-tight">
                <div className="truncate text-[15px] font-semibold tracking-tight text-foreground">
                  Yuki
                </div>
                <div className="truncate text-[11px] text-muted-foreground">管理后台</div>
              </div>
            </Link>
          )}
        </div>
        {renderNavSections({ collapsed: sidebarCollapsed })}
      </aside>

      {/* Main Column */}
      <div className="flex min-w-0 flex-1 flex-col">
        {/* Scroll-Edge Liquid Glass Toolbar: transparent & borderless at rest, reveals glass + compact title on scroll */}
        <header
          className={cn(
            'sticky top-0 z-30 flex h-[54px] shrink-0 items-center justify-between gap-3 px-4 transition-all duration-200 sm:px-6',
            scrolled ? 'apple-glass shadow-(--shadow-scroll-edge)' : 'bg-transparent',
          )}
        >
          <div className="flex min-w-0 items-center gap-2.5">
            <Button
              type="button"
              variant="ghost"
              size="icon-sm"
              aria-label="打开导航菜单"
              className="min-[900px]:hidden"
              onClick={() => setMobileNavOpen(true)}
            >
              <Menu className="size-4.5" strokeWidth={1.75} />
            </Button>

            <Button
              type="button"
              variant="ghost"
              size="icon-sm"
              aria-label={sidebarCollapsed ? '展开侧边栏' : '折叠为图标导轨'}
              aria-expanded={!sidebarCollapsed}
              className="hidden min-[900px]:inline-flex"
              onClick={toggleSidebar}
            >
              {sidebarCollapsed ? (
                <PanelLeftOpen className="size-4 text-muted-foreground" strokeWidth={1.75} />
              ) : (
                <PanelLeftClose className="size-4 text-muted-foreground" strokeWidth={1.75} />
              )}
            </Button>

            <span
              aria-hidden={!scrolled}
              className={cn(
                'truncate text-[15px] font-semibold tracking-tight text-foreground transition-opacity duration-200',
                scrolled ? 'opacity-100' : 'pointer-events-none opacity-0',
              )}
            >
              {currentNav.label}
            </span>
          </div>

          {/* Trailing Toolbar Group: Read-Only Pill, Command Search, Account Menu */}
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
              variant="outline"
              size="sm"
              aria-label="打开快速跳转命令面板"
              onClick={() => setCommandOpen(true)}
              className="gap-2 rounded-full px-3 text-muted-foreground"
            >
              <Command className="size-3.5" strokeWidth={1.75} aria-hidden="true" />
              <span className="hidden md:inline">快速跳转</span>
              <kbd className="hidden rounded-[5px] bg-(--fill-2) px-1.5 py-0.5 font-mono text-[10px] text-muted-foreground sm:inline">
                ⌘K
              </kbd>
            </Button>

            <Tooltip>
              <TooltipTrigger
                render={
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-sm"
                    aria-label={resolvedScheme === 'dark' ? '切换为浅色模式' : '切换为深色模式'}
                    onClick={toggleScheme}
                    className="rounded-full text-muted-foreground hover:text-foreground"
                  />
                }
              >
                {resolvedScheme === 'dark' ? (
                  <Sun className="size-4" strokeWidth={1.75} aria-hidden="true" />
                ) : (
                  <Moon className="size-4" strokeWidth={1.75} aria-hidden="true" />
                )}
              </TooltipTrigger>
              <TooltipContent side="bottom" sideOffset={8}>
                {resolvedScheme === 'dark' ? '切换为浅色模式' : '切换为深色模式'}
              </TooltipContent>
            </Tooltip>

            <DropdownMenu>
              <DropdownMenuTrigger
                render={
                  <Button
                    type="button"
                    variant="ghost"
                    size="sm"
                    aria-label="管理员账号菜单"
                    className="gap-2 rounded-full px-2"
                  >
                    <span className="flex size-7 shrink-0 items-center justify-center rounded-full bg-(--accent-fill) text-xs font-semibold text-white">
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
                <DropdownMenuGroup>
                  <DropdownMenuLabel>外观主题</DropdownMenuLabel>
                  <DropdownMenuItem onClick={() => setPreference('system')}>
                    <Monitor className="size-4" strokeWidth={1.75} />
                    <span className="flex-1">
                      跟随系统（{systemScheme === 'dark' ? '深色' : '浅色'}）
                    </span>
                    {preference === 'system' ? (
                      <Check className="size-3.5 text-(--accent-text)" strokeWidth={2.2} />
                    ) : null}
                  </DropdownMenuItem>
                  <DropdownMenuItem onClick={() => setPreference('light')}>
                    <Sun className="size-4" strokeWidth={1.75} />
                    <span className="flex-1">浅色模式</span>
                    {preference === 'light' ? (
                      <Check className="size-3.5 text-(--accent-text)" strokeWidth={2.2} />
                    ) : null}
                  </DropdownMenuItem>
                  <DropdownMenuItem onClick={() => setPreference('dark')}>
                    <Moon className="size-4" strokeWidth={1.75} />
                    <span className="flex-1">深色模式</span>
                    {preference === 'dark' ? (
                      <Check className="size-3.5 text-(--accent-text)" strokeWidth={2.2} />
                    ) : null}
                  </DropdownMenuItem>
                </DropdownMenuGroup>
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

        {/* Scrollable Content Canvas */}
        <main
          id="main-content"
          tabIndex={-1}
          className="min-w-0 flex-1 px-4 pt-1 pb-10 outline-none sm:px-7"
        >
          <Outlet />
        </main>
      </div>

      {/* Compact Navigation Drawer (< 900px) */}
      <Sheet open={mobileNavOpen} onOpenChange={setMobileNavOpen}>
        <SheetContent side="left" className="w-72 bg-(--bg-sidebar) p-0">
          <SheetHeader className="px-5 py-4">
            <SheetTitle className="flex items-center gap-2.5">
              <img src="/favicon.svg" alt="" className="size-6 rounded-[6px]" />
              <span>Yuki 管理后台</span>
            </SheetTitle>
          </SheetHeader>
          {renderNavSections({ onNavigate: () => setMobileNavOpen(false) })}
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
