import { cn } from '@/lib/utils'

export interface SegmentedOption<T extends string> {
  value: T
  label: string
  count?: number
}

interface SegmentedControlProps<T extends string> {
  value: T
  onValueChange: (value: T) => void
  options: Array<SegmentedOption<T>>
  ariaLabel: string
  className?: string
}

/**
 * Apple-style Segmented Control for 2-5 mutually exclusive choices (Apple HIG segmented-controls.md).
 */
export function SegmentedControl<T extends string>({
  value,
  onValueChange,
  options,
  ariaLabel,
  className,
}: SegmentedControlProps<T>) {
  return (
    <div
      role="tablist"
      aria-label={ariaLabel}
      className={cn(
        'inline-flex items-center rounded-[10px] bg-(--segment-track) p-[3px]',
        className,
      )}
    >
      {options.map((option) => {
        const selected = option.value === value
        return (
          <button
            key={option.value}
            type="button"
            role="tab"
            aria-selected={selected}
            onClick={() => onValueChange(option.value)}
            className={cn(
              'inline-flex min-h-[30px] items-center justify-center gap-1.5 rounded-[8px] px-3 py-1 text-[13px] font-medium whitespace-nowrap transition-all duration-150',
              selected
                ? 'bg-(--segment-selected) text-foreground shadow-[0_1px_3px_rgba(0,0,0,0.10),0_1px_1px_rgba(0,0,0,0.06)] dark:shadow-none'
                : 'text-muted-foreground hover:text-foreground',
            )}
          >
            <span>{option.label}</span>
            {option.count !== undefined ? (
              <span className="rounded-full bg-(--fill-2) px-1.5 text-[11px] tabular-nums text-muted-foreground">
                {option.count}
              </span>
            ) : null}
          </button>
        )
      })}
    </div>
  )
}
