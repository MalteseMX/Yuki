import { useState } from 'react'
import { act, fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { FilterBar } from '@/components/common/filter-bar'

describe('FilterBar IME safety and search UX', () => {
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

  it('commits cleared search value when clicking clear button without wiping other filters', () => {
    vi.useFakeTimers()
    const committed: string[] = []

    function Harness() {
      const [draft, setDraft] = useState('initial')
      return (
        <FilterBar
          searchValue={draft}
          onSearchChange={setDraft}
          onSearchSubmit={() => committed.push(draft)}
          searchAriaLabel="搜索触发器"
        />
      )
    }

    render(<Harness />)
    const clearBtn = screen.getByRole('button', { name: '清空搜索词' })
    fireEvent.click(clearBtn)
    act(() => {
      vi.advanceTimersByTime(10)
    })

    expect(committed).toEqual([''])
    vi.useRealTimers()
  })
})
