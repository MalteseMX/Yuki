import { cn } from '@/lib/cn.ts'

function Skeleton({ className, ...props }: React.ComponentProps<'div'>) {
  return (
    <div
      data-slot="skeleton"
      className={cn('animate-pulse rounded-[12px] bg-(--fill-2)', className)}
      {...props}
    />
  )
}

export { Skeleton }
