import * as React from 'react'
import { Input as InputPrimitive } from '@base-ui/react/input'
import { cn } from '@/lib/cn.ts'

function Input({ className, type, ...props }: React.ComponentProps<'input'>) {
  return (
    <InputPrimitive
      type={type}
      data-slot="input"
      className={cn(
        'h-9 w-full min-w-0 rounded-[10px] border-0 bg-(--fill-2) px-3 py-1.5 text-base text-foreground transition-[background-color,box-shadow] duration-150 outline-none placeholder:text-(--placeholder) focus-visible:ring-2 focus-visible:ring-(--accent) disabled:pointer-events-none disabled:cursor-not-allowed disabled:opacity-45 aria-invalid:ring-2 aria-invalid:ring-(--red-fill) md:text-sm',
        className,
      )}
      {...props}
    />
  )
}

export { Input }
