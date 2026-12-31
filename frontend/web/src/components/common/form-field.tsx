import type { ReactNode } from 'react'
import { Label } from '@/components/ui/label'
import { cn } from '@/lib/cn.ts'

interface FormFieldProps {
  htmlFor: string
  label: string
  required?: boolean
  hint?: string
  error?: string
  className?: string
  children: ReactNode
}

export function FormField({
  htmlFor,
  label,
  required = false,
  hint,
  error,
  className,
  children,
}: FormFieldProps) {
  const errorId = `${htmlFor}-error`
  const hintId = `${htmlFor}-hint`

  return (
    <div className={cn('space-y-1.5', className)}>
      <div className="flex items-baseline justify-between gap-2">
        <Label htmlFor={htmlFor} className="text-[13px] font-medium text-foreground">
          {label}
          {required ? (
            <span className="ml-0.5 text-(--status-danger-fg)" aria-hidden="true">
              *
            </span>
          ) : null}
        </Label>
      </div>
      {hint ? (
        <p id={hintId} className="text-xs leading-relaxed text-muted-foreground">
          {hint}
        </p>
      ) : null}
      {children}
      {error ? (
        <p id={errorId} role="alert" className="text-xs font-medium text-(--status-danger-fg)">
          {error}
        </p>
      ) : null}
    </div>
  )
}
