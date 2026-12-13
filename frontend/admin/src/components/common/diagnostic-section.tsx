import { useState } from 'react'
import { Check, ChevronDown, ChevronRight, Copy } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible'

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
  const [copiedKey, setCopiedKey] = useState<string | null>(null)

  const visibleFields = fields.filter((f) => f.value !== undefined && f.value !== null && f.value !== '')
  const formattedJson =
    rawJson !== undefined && rawJson !== null && Object.keys(rawJson as Record<string, unknown>).length > 0
      ? JSON.stringify(rawJson, null, 2)
      : null

  if (visibleFields.length === 0 && !formattedJson) {
    return null
  }

  const copyValue = async (key: string, text: string) => {
    try {
      await navigator.clipboard.writeText(text)
      setCopiedKey(key)
      toast.success('已复制到剪贴板')
      window.setTimeout(() => setCopiedKey(null), 1500)
    } catch {
      toast.error('复制失败，请手动选中复制')
    }
  }

  return (
    <Collapsible open={open} onOpenChange={setOpen} className="rounded-xl border border-border/70 bg-muted/30">
      <CollapsibleTrigger className="flex w-full cursor-pointer items-center justify-between px-3.5 py-2.5 text-left text-xs font-medium text-muted-foreground transition-colors hover:text-foreground">
        <span>技术诊断信息</span>
        {open ? <ChevronDown className="size-4" /> : <ChevronRight className="size-4" />}
      </CollapsibleTrigger>
      <CollapsibleContent className="space-y-3 border-t border-border/60 px-3.5 py-3">
        {visibleFields.length > 0 && (
          <dl className="space-y-2 text-xs">
            {visibleFields.map((field) => {
              const val = String(field.value)
              const isCopied = copiedKey === field.label
              return (
                <div key={field.label} className="flex items-start justify-between gap-2">
                  <dt className="shrink-0 text-muted-foreground">{field.label}</dt>
                  <dd className="flex min-w-0 items-center gap-1.5 font-mono text-[11px] text-foreground">
                    <span className="truncate">{val}</span>
                    <Button
                      type="button"
                      variant="ghost"
                      size="icon-xs"
                      aria-label={`复制${field.label}`}
                      onClick={() => void copyValue(field.label, val)}
                    >
                      {isCopied ? <Check className="size-3 text-emerald-600" /> : <Copy className="size-3" />}
                    </Button>
                  </dd>
                </div>
              )
            })}
          </dl>
        )}
        {formattedJson && (
          <div className="space-y-1.5">
            <div className="flex items-center justify-between">
              <span className="text-xs text-muted-foreground">附加明细</span>
              <Button
                type="button"
                variant="ghost"
                size="xs"
                onClick={() => void copyValue('__json__', formattedJson)}
              >
                {copiedKey === '__json__' ? (
                  <>
                    <Check className="size-3 text-emerald-600" />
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
            <pre className="max-h-56 overflow-auto rounded-lg bg-background p-2.5 font-mono text-[11px] leading-relaxed text-foreground">
              {formattedJson}
            </pre>
          </div>
        )}
      </CollapsibleContent>
    </Collapsible>
  )
}
