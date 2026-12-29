import { describe, expect, it } from 'vitest'
import {
  REASONING_EFFORT_OPTIONS,
  formatReasoningEffort,
  formatUsdMicros,
  middleTruncate,
} from '@/lib/formatters/labels'

describe('labels & backend enum alignment', () => {
  it('matches backend ReasoningEffort enum wire values exactly', () => {
    expect(REASONING_EFFORT_OPTIONS.map((o) => o.value)).toEqual([
      'none',
      'low',
      'medium',
      'high',
      'xhigh',
      'max',
    ])
    expect(formatReasoningEffort('off')).toBe('关闭深度思考')
    expect(formatReasoningEffort('max')).toBe('极致深度思考')
  })

  it('preserves prefix and suffix with middleTruncate', () => {
    expect(middleTruncate('12345678-abcd-ef01-2345-67890abcdef0', 8, 6)).toBe(
      '12345678…bcdef0',
    )
    expect(middleTruncate('short', 8, 6)).toBe('short')
  })

  it('formats micro USD amounts accurately', () => {
    expect(formatUsdMicros(0)).toBe('$0.00')
    expect(formatUsdMicros(5_250_000)).toBe('$5.25')
    expect(formatUsdMicros(2500)).toBe('$0.0025')
  })
})
