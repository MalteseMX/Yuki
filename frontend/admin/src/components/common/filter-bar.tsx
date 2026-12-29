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
 * Semantic <search><form> bar with IME-safe Enter handling (Modern Web Guidance ime-safe-enter-submit).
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

  const handleSubmit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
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
      <form
        onSubmit={handleSubmit}
        className="apple-hairline flex flex-wrap items-center gap-2.5 rounded-[14px] bg-card px-3.5 py-2.5"
      >
        {showSearch ? (
          <div className="relative min-w-52 flex-1 sm:max-w-sm">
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
              onChange={(e) => onSearchChange(e.target.value)}
              onKeyDown={handleKeyDown}
              placeholder={searchPlaceholder}
              className="pr-8 pl-9"
            />
            {searchValue ? (
              <button
                type="button"
                aria-label="清空搜索词"
                onClick={() => {
                  onSearchChange('')
                  if (onReset) {
                    onReset()
                  }
                }}
                className="absolute top-1/2 right-2 flex size-5 -translate-y-1/2 items-center justify-center rounded-full text-muted-foreground hover:bg-(--fill) hover:text-foreground"
              >
                <X className="size-3" strokeWidth={2} />
              </button>
            ) : null}
          </div>
        ) : null}

        {children}

        {showSearch && onSearchSubmit ? (
          <Button type="submit" variant="tinted" size="sm">
            查询
          </Button>
        ) : null}

        {hasActiveFilters && onReset ? (
          <Button type="button" variant="ghost" size="sm" onClick={onReset}>
            重置筛选
          </Button>
        ) : null}
      </form>
    </search>
  )
}
