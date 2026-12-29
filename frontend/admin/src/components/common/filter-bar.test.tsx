import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { FilterBar } from '@/components/common/filter-bar'

describe('FilterBar IME safety', () => {
  it('ignores Enter keydown during CJK IME composition (isComposing / keyCode 229)', () => {
    const onSubmit = vi.fn()
    render(
      <FilterBar
        searchValue="上海"
        onSearchChange={() => {}}
        onSearchSubmit={onSubmit}
        searchAriaLabel="搜索审计"
      />,
    )

    const input = screen.getByRole('searchbox', { name: '搜索审计' })
    const composingEvent = new KeyboardEvent('keydown', {
      key: 'Enter',
      bubbles: true,
      cancelable: true,
    })
    Object.defineProperty(composingEvent, 'isComposing', { value: true })
    input.dispatchEvent(composingEvent)

    expect(composingEvent.defaultPrevented).toBe(true)
    expect(onSubmit).not.toHaveBeenCalled()

    // Explicit form submit still works
    fireEvent.submit(input.closest('form')!)
    expect(onSubmit).toHaveBeenCalledTimes(1)
  })
})
