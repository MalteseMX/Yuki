import { useState } from 'react'
import { Check, ChevronDown, ChevronRight, Copy } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible'
import { useClipboard } from '@/hooks/use-clipboard'

export interface DiagnosticField {
  label: string
  value: string | null | undefined
}

interface DiagnosticSectionProps {
  fields: DiagnosticField[]
  rawJson?: unknown
}

export function DiagnosticSection({ fields, rawJson }: DiagnosticSectionProps) {
  const [open, setOpen] = useState(false)
  const { copiedKey, copy } = useClipboard()

  const visibleFields = fields.filter(
    (f) => f.value !== undefined && f.value !== null && f.value !== '',
  )
  const formattedJson =
    rawJson !== undefined &&
    rawJson !== null &&
    (typeof rawJson !== 'object' || Object.keys(rawJson as Record<string, unknown>).length > 0)
      ? typeof rawJson === 'string'
        ? rawJson
        : JSON.stringify(rawJson, null, 2)
      : null

  if (visibleFields.length === 0 && !formattedJson) {
    return null
  }

  return (
    <Collapsible
      open={open}
      onOpenChange={setOpen}
      className="apple-hairline rounded-[12px] bg-(--fill-2)/60"
    >
      <CollapsibleTrigger className="flex w-full cursor-pointer items-center justify-between px-3.5 py-2.5 text-left text-xs font-medium text-muted-foreground transition-colors hover:text-foreground">
        <span>技术诊断信息</span>
        {open ? (
          <ChevronDown className="size-4" strokeWidth={1.75} aria-hidden="true" />
        ) : (
          <ChevronRight className="size-4" strokeWidth={1.75} aria-hidden="true" />
        )}
      </CollapsibleTrigger>
      <CollapsibleContent className="space-y-3 border-t border-border/60 px-3.5 py-3">
        {visibleFields.length > 0 ? (
          <dl className="space-y-2 text-xs">
            {visibleFields.map((field) => {
              const val = String(field.value)
              const isCopied = copiedKey === field.label
              return (
                <div key={field.label} className="flex items-center justify-between gap-2">
                  <dt className="shrink-0 text-muted-foreground">{field.label}</dt>
                  <dd className="flex min-w-0 items-center gap-1.5 font-mono text-[11px] text-foreground">
                    <span className="truncate">{val}</span>
                    <Button
                      type="button"
                      variant="ghost"
                      size="icon-xs"
                      aria-label={`复制${field.label}`}
                      onClick={() => void copy(val, { key: field.label })}
                    >
                      {isCopied ? (
                        <Check className="size-3 text-(--status-success-fg)" />
                      ) : (
                        <Copy className="size-3" />
                      )}
                    </Button>
                  </dd>
                </div>
              )
            })}
          </dl>
        ) : null}

        {formattedJson ? (
          <div className="space-y-1.5">
            <div className="flex items-center justify-between">
              <span className="text-xs text-muted-foreground">原始明细</span>
              <Button
                type="button"
                variant="ghost"
                size="xs"
                onClick={() => void copy(formattedJson, { key: '__json__' })}
              >
                {copiedKey === '__json__' ? (
                  <>
                    <Check className="size-3 text-(--status-success-fg)" />
                    已复制
                  </>
                ) : (
                  <>
                    <Copy className="size-3" />
                    复制明细
                  </>
                )}
              </Button>
            </div>
            <pre className="max-h-56 overflow-auto rounded-[10px] bg-card p-2.5 font-mono text-[11px] leading-relaxed text-foreground">
              {formattedJson}
            </pre>
          </div>
        ) : null}
      </CollapsibleContent>
    </Collapsible>
  )
}
