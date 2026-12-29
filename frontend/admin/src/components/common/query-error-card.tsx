import { AlertCircle, RotateCcw } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { getErrorMessage } from '@/lib/api/error-map'

interface QueryErrorCardProps {
  error: unknown
  onRetry: () => void
}

export function QueryErrorCard({ error, onRetry }: QueryErrorCardProps) {
  return (
    <div
      role="alert"
      className="flex flex-wrap items-center justify-between gap-3 rounded-[14px] border border-(--status-danger-fg)/25 bg-(--status-danger-bg) px-4 py-3 text-sm text-(--status-danger-fg)"
    >
      <div className="flex items-center gap-2.5">
        <AlertCircle className="size-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
        <span>{getErrorMessage(error)}</span>
      </div>
      <Button type="button" variant="outline" size="sm" onClick={onRetry}>
        <RotateCcw className="size-3.5" strokeWidth={1.75} />
        重试
      </Button>
    </div>
  )
}
