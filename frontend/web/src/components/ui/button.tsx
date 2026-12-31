import { Button as ButtonPrimitive } from '@base-ui/react/button'
import { cva, type VariantProps } from 'class-variance-authority'
import { cn } from '@/lib/cn.ts'

const buttonVariants = cva(
  "group/button inline-flex shrink-0 items-center justify-center rounded-[10px] border-0 text-sm font-medium whitespace-nowrap transition-[transform,opacity,background-color,color,box-shadow] duration-150 outline-none select-none active:not-aria-[haspopup]:scale-[0.97] active:not-aria-[haspopup]:opacity-85 disabled:pointer-events-none disabled:opacity-45 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
  {
    variants: {
      variant: {
        default: 'bg-(--accent-fill) text-white hover:brightness-95',
        tinted: 'bg-(--fill-2) text-(--accent-text) hover:bg-(--fill)',
        outline:
          'bg-card text-foreground shadow-(--shadow-control) hover:bg-(--fill-2) aria-expanded:bg-(--fill-2)',
        secondary:
          'bg-(--fill-2) text-foreground hover:bg-(--fill) aria-expanded:bg-(--fill)',
        ghost:
          'bg-transparent text-foreground hover:bg-(--fill-2) aria-expanded:bg-(--fill-2)',
        destructive: 'bg-(--red-fill) text-white hover:brightness-95',
        'destructive-tinted':
          'bg-(--status-danger-bg) text-(--status-danger-fg) hover:brightness-95',
        link: 'bg-transparent text-(--accent-text) underline-offset-4 hover:underline',
      },
      size: {
        default: 'h-9 min-h-[36px] gap-1.5 px-3.5',
        xs: "h-7 min-h-[28px] gap-1 rounded-[8px] px-2.5 text-xs [&_svg:not([class*='size-'])]:size-3.5",
        sm: 'h-8.5 min-h-[34px] gap-1.5 px-3 text-[13px]',
        lg: 'h-10.5 min-h-[42px] gap-2 rounded-[12px] px-4 text-[15px] font-semibold',
        icon: 'size-9 min-h-[36px] min-w-[36px]',
        'icon-xs': "size-7 min-h-[28px] min-w-[28px] rounded-[8px] [&_svg:not([class*='size-'])]:size-3.5",
        'icon-sm': 'size-8.5 min-h-[34px] min-w-[34px]',
        'icon-lg': 'size-10.5 min-h-[42px] min-w-[42px] rounded-[12px]',
      },
    },
    defaultVariants: {
      variant: 'default',
      size: 'default',
    },
  },
)

function Button({
  className,
  variant = 'default',
  size = 'default',
  ...props
}: ButtonPrimitive.Props & VariantProps<typeof buttonVariants>) {
  return (
    <ButtonPrimitive
      data-slot="button"
      className={cn(buttonVariants({ variant, size, className }))}
      {...props}
    />
  )
}

export { Button, buttonVariants }
