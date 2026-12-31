import { Switch as SwitchPrimitive } from '@base-ui/react/switch'
import { cn } from '@/lib/cn.ts'

function Switch({
  className,
  size = 'default',
  ...props
}: SwitchPrimitive.Root.Props & {
  size?: 'sm' | 'default'
}) {
  return (
    <SwitchPrimitive.Root
      data-slot="switch"
      data-size={size}
      className={cn(
        'peer group/switch relative inline-flex shrink-0 items-center rounded-full p-0.5 transition-colors duration-200 outline-none after:absolute after:-inset-x-2 after:-inset-y-2 data-[size=default]:h-[26px] data-[size=default]:w-[44px] data-[size=sm]:h-[22px] data-[size=sm]:w-[36px] data-checked:bg-(--green) data-unchecked:bg-(--switch-off) data-disabled:cursor-not-allowed data-disabled:opacity-45',
        className,
      )}
      {...props}
    >
      <SwitchPrimitive.Thumb
        data-slot="switch-thumb"
        className="pointer-events-none block rounded-full bg-white shadow-xs transition-transform duration-200 group-data-[size=default]/switch:size-[22px] group-data-[size=sm]/switch:size-[18px] group-data-[size=default]/switch:data-checked:translate-x-[18px] group-data-[size=sm]/switch:data-checked:translate-x-[14px] data-unchecked:translate-x-0"
      />
    </SwitchPrimitive.Root>
  )
}

export { Switch }
