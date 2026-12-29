import { useCallback, useMemo } from 'react'
import { useSearchParams } from 'react-router'

export function useUrlFilters<T extends Record<string, string>>(defaults: T) {
  const [searchParams, setSearchParams] = useSearchParams()

  const values = useMemo(() => {
    const result = { ...defaults }
    for (const key of Object.keys(defaults) as Array<keyof T>) {
      const raw = searchParams.get(String(key))
      if (raw !== null && raw !== '') {
        result[key] = raw as T[keyof T]
      }
    }
    return result
  }, [defaults, searchParams])

  const setFilters = useCallback(
    (patch: Partial<T>, options?: { replace?: boolean }) => {
      setSearchParams(
        (prev) => {
          const next = new URLSearchParams(prev)
          for (const [k, v] of Object.entries(patch)) {
            const def = defaults[k as keyof T]
            if (v === undefined || v === '' || v === def) {
              next.delete(k)
            } else {
              next.set(k, v)
            }
          }
          return next
        },
        { replace: options?.replace ?? true },
      )
    },
    [defaults, setSearchParams],
  )

  const resetFilters = useCallback(() => {
    setSearchParams(
      (prev) => {
        const next = new URLSearchParams(prev)
        for (const k of Object.keys(defaults)) {
          next.delete(k)
        }
        return next
      },
      { replace: true },
    )
  }, [defaults, setSearchParams])

  return { values, setFilters, resetFilters }
}
