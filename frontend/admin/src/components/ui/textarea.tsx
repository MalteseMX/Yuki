import * as React from 'react'
import { cn } from '@/lib/utils'

function Textarea({ className, ...props }: React.ComponentProps<'textarea'>) {
  return (
    <textarea
      data-slot="textarea"
      className={cn(
        'flex field-sizing-content min-h-20 w-full rounded-[10px] border border-transparent bg-(--fill-2) px-3 py-2 text-base text-foreground transition-[border-color,background-color,box-shadow] duration-150 outline-none placeholder:text-(--placeholder) focus-visible:border-(--accent) focus-visible:bg-card disabled:cursor-not-allowed disabled:opacity-45 aria-invalid:border-(--red-fill) md:text-sm',
        className,
      )}
      {...props}
    />
  )
}

export { Textarea }
