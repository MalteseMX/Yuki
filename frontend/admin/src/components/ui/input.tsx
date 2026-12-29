import * as React from 'react'
import { Input as InputPrimitive } from '@base-ui/react/input'
import { cn } from '@/lib/utils'

function Input({ className, type, ...props }: React.ComponentProps<'input'>) {
  return (
    <InputPrimitive
      type={type}
      data-slot="input"
      className={cn(
        'h-9 w-full min-w-0 rounded-[10px] border border-transparent bg-(--fill-2) px-3 py-1.5 text-base text-foreground transition-[border-color,background-color,box-shadow] duration-150 outline-none placeholder:text-(--placeholder) focus-visible:border-(--accent) focus-visible:bg-card disabled:pointer-events-none disabled:cursor-not-allowed disabled:opacity-45 aria-invalid:border-(--red-fill) md:h-8.5 md:text-sm',
        className,
      )}
      {...props}
    />
  )
}

export { Input }
