import { ChevronLeft, ChevronRight } from 'lucide-react'
import { Button } from '@/components/ui/button'

interface PaginationBarProps {
  offset: number
  pageSize: number
  itemCount: number
  isFetching?: boolean
  onOffsetChange: (nextOffset: number) => void
}

export function PaginationBar({
  offset,
  pageSize,
  itemCount,
  isFetching = false,
  onOffsetChange,
}: PaginationBarProps) {
  const currentPage = Math.floor(offset / pageSize) + 1
  const hasPrev = offset > 0
  const hasNext = itemCount >= pageSize

  if (!hasPrev && !hasNext) {
    return null
  }

  return (
    <nav aria-label="列表分页" className="flex items-center justify-end gap-2">
      <span className="text-xs tabular-nums text-muted-foreground">第 {currentPage} 页</span>
      <Button
        type="button"
        variant="outline"
        size="sm"
        disabled={!hasPrev || isFetching}
        onClick={() => onOffsetChange(Math.max(0, offset - pageSize))}
      >
        <ChevronLeft className="size-4" strokeWidth={1.75} />
        上一页
      </Button>
      <Button
        type="button"
        variant="outline"
        size="sm"
        disabled={!hasNext || isFetching}
        onClick={() => onOffsetChange(offset + pageSize)}
      >
        下一页
        <ChevronRight className="size-4" strokeWidth={1.75} />
      </Button>
    </nav>
  )
}
