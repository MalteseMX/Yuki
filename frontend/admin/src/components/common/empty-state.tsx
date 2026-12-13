import type { ReactNode } from 'react'

interface EmptyStateProps {
  icon: ReactNode
  title: string
  action?: ReactNode
}

export function EmptyState({ icon, title, action }: EmptyStateProps) {
  return (
    <div className="flex flex-col items-center justify-center gap-3 rounded-2xl border border-dashed border-border/80 bg-muted/20 px-6 py-12 text-center">
      <div className="flex size-10 items-center justify-center rounded-xl bg-muted text-muted-foreground">
        {icon}
      </div>
      <p className="text-sm font-medium text-muted-foreground">{title}</p>
      {action ? <div className="pt-1">{action}</div> : null}
    </div>
  )
}
