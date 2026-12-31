import { Separator as SeparatorPrimitive } from '@base-ui/react/separator'
import { cn } from '@/lib/cn.ts'

function Separator({
  className,
  orientation = 'horizontal',
  ...props
}: SeparatorPrimitive.Props) {
  return (
    <SeparatorPrimitive
      data-slot="separator"
      orientation={orientation}
      className={cn(
        'shrink-0 bg-(--separator) data-horizontal:h-[0.5px] data-horizontal:w-full data-vertical:w-[0.5px] data-vertical:self-stretch',
        className,
      )}
      {...props}
    />
  )
}

export { Separator }
