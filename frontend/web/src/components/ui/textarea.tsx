import * as React from 'react'
import { cn } from '@/lib/cn.ts'

function Textarea({ className, ...props }: React.ComponentProps<'textarea'>) {
  return (
    <textarea
      data-slot="textarea"
      className={cn(
        'flex field-sizing-content min-h-20 w-full rounded-[10px] border-0 bg-(--fill-2) px-3 py-2 text-base text-foreground transition-[background-color,box-shadow] duration-150 outline-none placeholder:text-(--placeholder) focus-visible:ring-2 focus-visible:ring-(--accent) disabled:cursor-not-allowed disabled:opacity-45 aria-invalid:ring-2 aria-invalid:ring-(--red-fill) md:text-sm',
        className,
      )}
      {...props}
    />
  )
}

export { Textarea }
