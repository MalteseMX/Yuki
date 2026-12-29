import type { ReactNode } from 'react'

interface EmptyStateProps {
  icon: ReactNode
  title: string
  description?: string
  action?: ReactNode
}

/**
 * Calm borderless empty state (Apple HIG loading.md / writing.md).
 */
export function EmptyState({ icon, title, description, action }: EmptyStateProps) {
  return (
    <div className="flex flex-col items-center justify-center gap-2.5 px-6 py-16 text-center">
      <div className="flex size-12 items-center justify-center rounded-full bg-(--fill-2) text-muted-foreground [&>svg]:size-5">
        {icon}
      </div>
      <div className="space-y-1">
        <p className="text-[15px] font-medium text-foreground">{title}</p>
        {description ? (
          <p className="mx-auto max-w-sm text-[13px] leading-relaxed text-muted-foreground">
            {description}
          </p>
        ) : null}
      </div>
      {action ? <div className="pt-2">{action}</div> : null}
    </div>
  )
}
