import { AlertTriangle, CheckCircle2, Circle, Info, XCircle } from 'lucide-react'
import { Badge } from '@/components/ui/badge'
import { toneBadgeClass, type SemanticTone } from '@/lib/formatters/labels'
import { cn } from '@/lib/utils'

interface StatusBadgeProps {
  label: string
  tone: SemanticTone
  className?: string
}

/**
 * Conveys status via both icon shape and text label, never color alone (Apple HIG accessibility.md).
 */
export function StatusBadge({ label, tone, className }: StatusBadgeProps) {
  return (
    <Badge variant="outline" className={cn('gap-1 font-medium', toneBadgeClass(tone), className)}>
      {tone === 'success' ? (
        <CheckCircle2 className="size-3 shrink-0" strokeWidth={2} aria-hidden="true" />
      ) : tone === 'warning' ? (
        <AlertTriangle className="size-3 shrink-0" strokeWidth={2} aria-hidden="true" />
      ) : tone === 'destructive' ? (
        <XCircle className="size-3 shrink-0" strokeWidth={2} aria-hidden="true" />
      ) : tone === 'default' ? (
        <Info className="size-3 shrink-0" strokeWidth={2} aria-hidden="true" />
      ) : (
        <Circle className="size-2.5 shrink-0 fill-current opacity-60" aria-hidden="true" />
      )}
      <span>{label}</span>
    </Badge>
  )
}
