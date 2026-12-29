import { useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router'
import { CornerDownLeft, Moon, Search, ShieldCheck, Sun } from 'lucide-react'
import { Dialog, DialogContent, DialogTitle } from '@/components/ui/dialog'
import { NAV_ITEMS } from '@/components/layout/nav-items'
import { useColorScheme } from '@/stores/color-scheme-context'

interface CommandPaletteProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  onOpenSecurity: () => void
}

/**
 * macOS Spotlight-style quick navigation & command palette (Cmd+K / Ctrl+K).
 */
export function CommandPalette({ open, onOpenChange, onOpenSecurity }: CommandPaletteProps) {
  const navigate = useNavigate()
  const { resolvedScheme, toggleScheme } = useColorScheme()
  const [query, setQuery] = useState('')
  const [activeIndex, setActiveIndex] = useState(0)

  const commands = useMemo(() => {
    const base = [
      ...NAV_ITEMS.map((item) => ({
        id: item.path,
        label: item.label,
        subtitle: item.group,
        keywords: item.keywords,
        icon: item.icon,
        run: () => navigate(item.path),
      })),
      {
        id: '__security__',
        label: '账号安全与两步验证',
        subtitle: '当前管理员',
        keywords: ['security', 'totp', 'mfa', 'password', 'session', '密码', '会话'],
        icon: ShieldCheck,
        run: onOpenSecurity,
      },
      {
        id: '__theme__',
        label: resolvedScheme === 'dark' ? '切换为浅色模式' : '切换为深色模式',
        subtitle: '外观主题',
        keywords: ['dark', 'light', 'theme', 'appearance', '深色', '浅色', '暗黑', '主题', '外观'],
        icon: resolvedScheme === 'dark' ? Sun : Moon,
        run: toggleScheme,
      },
    ]
    const trimmed = query.trim().toLowerCase()
    if (!trimmed) {
      return base
    }
    return base.filter(
      (cmd) =>
        cmd.label.toLowerCase().includes(trimmed) ||
        cmd.subtitle.toLowerCase().includes(trimmed) ||
        cmd.keywords.some((kw) => kw.toLowerCase().includes(trimmed)),
    )
  }, [navigate, onOpenSecurity, query, resolvedScheme, toggleScheme])

  const boundedIndex = commands.length === 0 ? 0 : Math.min(activeIndex, commands.length - 1)

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault()
        onOpenChange(!open)
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [open, onOpenChange])

  const handleOpenChange = (nextOpen: boolean) => {
    if (!nextOpen) {
      setQuery('')
      setActiveIndex(0)
    }
    onOpenChange(nextOpen)
  }

  const execute = (index: number) => {
    const target = commands[index]
    if (!target) return
    handleOpenChange(false)
    target.run()
  }

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogContent
        showCloseButton={false}
        className="apple-glass top-[20%] translate-y-0 gap-0 overflow-hidden rounded-[20px] p-0 shadow-(--shadow-modal) sm:max-w-lg"
      >
        <DialogTitle className="sr-only">快速跳转与命令面板</DialogTitle>
        <div className="flex items-center gap-2.5 border-b border-(--separator) px-4 py-3.5">
          <Search className="size-4 shrink-0 text-muted-foreground" strokeWidth={1.75} aria-hidden="true" />
          <input
            type="search"
            autoFocus
            spellCheck={false}
            value={query}
            onChange={(e) => {
              setQuery(e.target.value)
              setActiveIndex(0)
            }}
            onKeyDown={(e) => {
              if (e.nativeEvent.isComposing || e.keyCode === 229) {
                return
              }
              if (e.key === 'ArrowDown') {
                e.preventDefault()
                setActiveIndex((prev) => (commands.length ? (prev + 1) % commands.length : 0))
              } else if (e.key === 'ArrowUp') {
                e.preventDefault()
                setActiveIndex((prev) =>
                  commands.length ? (prev - 1 + commands.length) % commands.length : 0,
                )
              } else if (e.key === 'Enter') {
                e.preventDefault()
                execute(boundedIndex)
              }
            }}
            placeholder="跳转页面或执行命令…"
            aria-label="搜索页面或命令"
            className="w-full bg-transparent text-[15px] text-foreground outline-none placeholder:text-(--placeholder)"
          />
          <kbd className="hidden rounded-[6px] bg-(--fill-2) px-1.5 py-0.5 font-mono text-[11px] text-muted-foreground sm:inline">
            ESC
          </kbd>
        </div>

        <ul
          role="listbox"
          aria-label="匹配命令"
          className="max-h-[min(65dvh,520px)] overflow-y-auto p-2"
        >
          {commands.length === 0 ? (
            <li className="px-3 py-10 text-center text-sm text-muted-foreground">
              未找到匹配的页面或命令
            </li>
          ) : (
            commands.map((cmd, idx) => {
              const Icon = cmd.icon
              const active = idx === boundedIndex
              return (
                <li key={cmd.id} role="option" aria-selected={active}>
                  <button
                    type="button"
                    onMouseEnter={() => setActiveIndex(idx)}
                    onClick={() => execute(idx)}
                    className={`flex w-full items-center justify-between gap-3 rounded-[10px] px-3 py-2 text-left text-sm transition-colors ${
                      active
                        ? 'bg-(--accent-fill) text-white'
                        : 'text-foreground hover:bg-(--fill-2)'
                    }`}
                  >
                    <span className="flex items-center gap-2.5">
                      <Icon className="size-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
                      <span className="font-medium">{cmd.label}</span>
                    </span>
                    <span
                      className={`flex items-center gap-1.5 text-xs ${
                        active ? 'text-white/85' : 'text-muted-foreground'
                      }`}
                    >
                      <span>{cmd.subtitle}</span>
                      {active ? <CornerDownLeft className="size-3.5" aria-hidden="true" /> : null}
                    </span>
                  </button>
                </li>
              )
            })
          )}
        </ul>
      </DialogContent>
    </Dialog>
  )
}
