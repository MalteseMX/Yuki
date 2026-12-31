import { AlertTriangle, XCircle } from 'lucide-react';
import { Badge } from '@/components/ui/badge.tsx';
import { cn } from '@/lib/cn.ts';

export type SemanticTone =
  | 'success'
  | 'warning'
  | 'destructive'
  | 'info'
  | 'secondary'
  | 'outline';

function toneBadgeClass(tone: SemanticTone): string {
  switch (tone) {
    case 'success':
      return 'bg-(--status-success-bg) text-(--status-success-fg)';
    case 'warning':
      return 'bg-(--status-warning-bg) text-(--status-warning-fg)';
    case 'destructive':
      return 'bg-(--status-danger-bg) text-(--status-danger-fg)';
    case 'info':
      return 'bg-(--status-info-bg) text-(--status-info-fg)';
    case 'secondary':
      return 'bg-(--status-neutral-bg) text-(--status-neutral-fg)';
    case 'outline':
      return 'bg-transparent text-muted-foreground border border-(--border-subtle)';
  }
}

interface StatusBadgeProps {
  label: string;
  tone: SemanticTone;
  className?: string;
}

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
  );
}
