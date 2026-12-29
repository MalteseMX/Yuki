import { AlertTriangle, XCircle } from 'lucide-react'
import { Badge } from '@/components/ui/badge'
import { toneBadgeClass, type SemanticTone } from '@/lib/formatters/labels'
import { cn } from '@/lib/utils'

interface StatusBadgeProps {
  label: string
  tone: SemanticTone
  className?: string
}

/**
 * Calm borderless Apple status pill. Conveys status via explicit text label plus
 * shape/icon cues for warning and destructive states (Apple HIG accessibility.md).
 */
export function StatusBadge({ label, tone, className }: StatusBadgeProps) {
  return (
    <Badge className={cn('gap-1.5 font-medium', toneBadgeClass(tone), className)}>
      {tone === 'warning' ? (
        <AlertTriangle className="size-3 shrink-0" strokeWidth={2.2} aria-hidden="true" />
      ) : tone === 'destructive' ? (
        <XCircle className="size-3 shrink-0" strokeWidth={2.2} aria-hidden="true" />
      ) : (
        <span
          className={cn(
            'size-1.5 shrink-0 rounded-full bg-current',
            tone === 'outline' || tone === 'secondary' ? 'opacity-55' : 'opacity-90',
          )}
          aria-hidden="true"
        />
      )}
      <span>{label}</span>
    </Badge>
  )
}
