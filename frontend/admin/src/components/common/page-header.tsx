import type { ReactNode } from 'react'

interface PageHeaderProps {
  title: string
  subtitle?: string
  badge?: ReactNode
  actions?: ReactNode
}

/**
 * Single semantic H1 header per admin page (Apple HIG typography & accessibility).
 */
export function PageHeader({ title, subtitle, badge, actions }: PageHeaderProps) {
  return (
    <div className="flex flex-wrap items-start justify-between gap-3">
      <div className="min-w-0 space-y-0.5">
        <div className="flex flex-wrap items-center gap-2.5">
          <h1
            id="page-heading"
            tabIndex={-1}
            className="text-[22px] leading-7 font-semibold tracking-[-0.015em] text-foreground outline-none"
          >
            {title}
          </h1>
          {badge}
        </div>
        {subtitle ? <p className="text-[13px] text-muted-foreground">{subtitle}</p> : null}
      </div>
      {actions ? <div className="flex flex-wrap items-center gap-2">{actions}</div> : null}
    </div>
  )
}
