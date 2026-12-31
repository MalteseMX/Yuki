import { useEffect, useRef } from 'react'
import type { FormEvent, KeyboardEvent, ReactNode } from 'react'
import { Search, X } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'

interface FilterBarProps {
  searchValue?: string
  onSearchChange?: (value: string) => void
  onSearchSubmit?: () => void
  searchPlaceholder?: string
  searchAriaLabel?: string
  hasActiveFilters?: boolean
  onReset?: () => void
  children?: ReactNode
}

/**
 * Borderless macOS-style search & filter bar placed directly on the grouped canvas.
 * Supports instant Enter submit and IME-safe debounced live filtering (Apple HIG search-fields.md).
 */
export function FilterBar({
  searchValue,
  onSearchChange,
  onSearchSubmit,
  searchPlaceholder = '搜索关键词',
  searchAriaLabel = '搜索',
  hasActiveFilters = false,
  onReset,
  children,
}: FilterBarProps) {
  const showSearch = searchValue !== undefined && onSearchChange !== undefined
  const composingRef = useRef(false)
  const debounceTimerRef = useRef<number | null>(null)
  const submitRef = useRef(onSearchSubmit)

  useEffect(() => {
    submitRef.current = onSearchSubmit
  }, [onSearchSubmit])

  useEffect(() => {
    return () => {
      if (debounceTimerRef.current !== null) {
        window.clearTimeout(debounceTimerRef.current)
      }
    }
  }, [])

  const scheduleSubmit = (delayMs: number) => {
    if (!submitRef.current) return
    if (debounceTimerRef.current !== null) {
      window.clearTimeout(debounceTimerRef.current)
    }
    debounceTimerRef.current = window.setTimeout(() => {
      debounceTimerRef.current = null
      submitRef.current?.()
    }, delayMs)
  }

  const handleSubmit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (debounceTimerRef.current !== null) {
      window.clearTimeout(debounceTimerRef.current)
      debounceTimerRef.current = null
    }
    onSearchSubmit?.()
  }

  const handleKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter') {
      // Prevent premature submit while composing CJK characters via IME.
      if (e.nativeEvent.isComposing || e.keyCode === 229) {
        e.preventDefault()
        return
      }
    }
  }

  return (
    <search aria-label="列表筛选与搜索">
      <form onSubmit={handleSubmit} className="flex flex-wrap items-center gap-2.5">
        {showSearch ? (
          <div className="relative w-full min-w-0 sm:w-auto sm:min-w-56 sm:flex-1 sm:max-w-sm">
            <Search
              className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
              strokeWidth={1.75}
              aria-hidden="true"
            />
            <Input
              type="search"
              aria-label={searchAriaLabel}
              enterKeyHint="search"
              spellCheck={false}
              value={searchValue}
              onCompositionStart={() => {
                composingRef.current = true
              }}
              onCompositionEnd={() => {
                composingRef.current = false
                scheduleSubmit(280)
              }}
              onChange={(e) => {
                onSearchChange(e.target.value)
                if (!composingRef.current) {
                  scheduleSubmit(320)
                }
              }}
              onKeyDown={handleKeyDown}
              placeholder={searchPlaceholder}
              className="rounded-[12px] bg-card pr-8 pl-9 shadow-(--shadow-control)"
            />
            {searchValue ? (
              <button
                type="button"
                aria-label="清空搜索词"
                onClick={() => {
                  onSearchChange('')
                  if (submitRef.current) {
                    scheduleSubmit(0)
                  } else if (onReset) {
                    onReset()
                  }
                }}
                className="absolute top-1/2 right-2 flex size-5 -translate-y-1/2 items-center justify-center rounded-full bg-(--fill-2) text-muted-foreground transition-colors hover:bg-(--fill) hover:text-foreground"
              >
                <X className="size-3" strokeWidth={2.25} />
              </button>
            ) : null}
          </div>
        ) : null}

        {children}

        {hasActiveFilters && onReset ? (
          <Button
            type="button"
            variant="ghost"
            size="sm"
            onClick={onReset}
            className="text-(--accent-text) hover:bg-(--status-info-bg) hover:text-(--accent-text)"
          >
            重置筛选
          </Button>
        ) : null}
      </form>
    </search>
  )
}
