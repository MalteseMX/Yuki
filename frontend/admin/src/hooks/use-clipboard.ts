import { useCallback, useRef, useState } from 'react'
import { toast } from 'sonner'

export function useClipboard(resetMs = 1500) {
  const [copiedKey, setCopiedKey] = useState<string | null>(null)
  const timerRef = useRef<number | null>(null)

  const copy = useCallback(
    async (text: string, options?: { key?: string; successMessage?: string }) => {
      const key = options?.key ?? text
      try {
        await navigator.clipboard.writeText(text)
        setCopiedKey(key)
        toast.success(options?.successMessage ?? '已复制到剪贴板')
        if (timerRef.current !== null) {
          window.clearTimeout(timerRef.current)
        }
        timerRef.current = window.setTimeout(() => {
          setCopiedKey(null)
          timerRef.current = null
        }, resetMs)
        return true
      } catch {
        toast.error('复制失败，请手动选中复制')
        return false
      }
    },
    [resetMs],
  )

  return { copiedKey, copy }
}
