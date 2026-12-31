import type { ReactNode } from 'react'

interface PageHeaderProps {
  title: string
  subtitle?: string
  badge?: ReactNode
  actions?: ReactNode
}

/**
 * Single semantic H1 large-title header per admin page (Apple HIG typography.md).
 */
export function PageHeader({ title, subtitle, badge, actions }: PageHeaderProps) {
  return (
    <div className="flex min-w-0 flex-wrap items-end justify-between gap-4">
      <div className="min-w-0 space-y-1">
        <div className="flex flex-wrap items-center gap-2.5">
          <h1
            id="page-heading"
            tabIndex={-1}
            className="text-[26px] leading-8 font-bold tracking-[-0.02em] text-foreground outline-none"
          >
            {title}
          </h1>
          {badge}
        </div>
        {subtitle ? (
          <p className="text-[13.5px] leading-5 text-muted-foreground">{subtitle}</p>
        ) : null}
      </div>
      {actions ? (
        <div className="flex min-w-0 max-w-full flex-wrap items-center gap-2">{actions}</div>
      ) : null}
    </div>
  )
}
