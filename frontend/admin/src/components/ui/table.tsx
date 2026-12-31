import * as React from 'react'
import { cn } from '@/lib/utils'

function Table({
  className,
  caption,
  responsive = 'stack',
  ...props
}: React.ComponentProps<'table'> & {
  caption?: string
  responsive?: 'stack' | 'scroll'
}) {
  const tableRef = React.useRef<HTMLTableElement>(null)

  // Mirror thead column labels into data-label attributes so narrow @container stacked
  // cards always match their semantic table headers without duplicating markup.
  React.useEffect(() => {
    const table = tableRef.current
    if (!table || responsive !== 'stack') return
    const headers = Array.from(table.querySelectorAll('thead th')).map(
      (th) => th.textContent?.trim() ?? '',
    )
    if (headers.length === 0) return
    for (const row of table.querySelectorAll('tbody tr')) {
      const cells = row.querySelectorAll('td')
      cells.forEach((td, idx) => {
        if (td.colSpan > 1) return
        if (!td.hasAttribute('data-label')) {
          td.setAttribute('data-label', headers[idx] ?? '')
        }
      })
    }
  })

  return (
    <div
      data-slot="table-container"
      data-responsive={responsive}
      tabIndex={0}
      role="region"
      aria-label={caption ?? '数据表格'}
      className="apple-table-wrap relative w-full max-w-full overflow-x-auto focus-visible:outline-2 focus-visible:outline-(--accent)"
    >
      <table
        ref={tableRef}
        data-slot="table"
        data-responsive={responsive}
        className={cn('apple-table w-full caption-bottom border-collapse text-sm', className)}
        {...props}
      >
        {caption ? <caption className="sr-only">{caption}</caption> : null}
        {props.children}
      </table>
    </div>
  )
}

function TableHeader({ className, ...props }: React.ComponentProps<'thead'>) {
  return (
    <thead
      data-slot="table-header"
      className={cn(
        'sticky top-0 z-10 bg-card [&_tr]:border-b [&_tr]:border-(--separator)',
        className,
      )}
      {...props}
    />
  )
}

function TableBody({ className, ...props }: React.ComponentProps<'tbody'>) {
  return (
    <tbody
      data-slot="table-body"
      className={cn('[&_tr:last-child]:border-0', className)}
      {...props}
    />
  )
}

function TableFooter({ className, ...props }: React.ComponentProps<'tfoot'>) {
  return (
    <tfoot
      data-slot="table-footer"
      className={cn('border-t border-(--separator) font-medium', className)}
      {...props}
    />
  )
}

function TableRow({
  className,
  selected = false,
  ...props
}: React.ComponentProps<'tr'> & { selected?: boolean }) {
  return (
    <tr
      data-slot="table-row"
      data-selected={selected ? 'true' : undefined}
      aria-selected={selected || undefined}
      className={cn('border-b border-(--separator)/55', className)}
      {...props}
    />
  )
}

function TableHead({
  className,
  scope = 'col',
  ...props
}: React.ComponentProps<'th'>) {
  return (
    <th
      scope={scope}
      data-slot="table-head"
      className={cn(
        'h-10 px-3.5 text-left align-middle text-[12px] font-medium whitespace-nowrap text-muted-foreground first:pl-5 last:pr-5',
        className,
      )}
      {...props}
    />
  )
}

function TableCell({ className, ...props }: React.ComponentProps<'td'>) {
  return (
    <td
      data-slot="table-cell"
      className={cn(
        'px-3.5 py-3 align-middle text-[13.5px] whitespace-nowrap first:pl-5 last:pr-5',
        className,
      )}
      {...props}
    />
  )
}

function TableCaption({ className, ...props }: React.ComponentProps<'caption'>) {
  return (
    <caption
      data-slot="table-caption"
      className={cn('mt-3 text-xs text-muted-foreground', className)}
      {...props}
    />
  )
}

export {
  Table,
  TableHeader,
  TableBody,
  TableFooter,
  TableHead,
  TableRow,
  TableCell,
  TableCaption,
}
