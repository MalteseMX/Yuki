import { act, fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ColorSchemeProvider, useColorScheme } from '@/stores/color-scheme-context'

function Probe() {
  const { preference, resolvedScheme, setPreference, toggleScheme } = useColorScheme()
  return (
    <div>
      <span data-testid="pref">{preference}</span>
      <span data-testid="resolved">{resolvedScheme}</span>
      <button type="button" onClick={toggleScheme}>
        toggle
      </button>
      <button type="button" onClick={() => setPreference('dark')}>
        pin-dark
      </button>
      <button type="button" onClick={() => setPreference('system')}>
        reset-system
      </button>
    </div>
  )
}

describe('ColorSchemeProvider', () => {
  beforeEach(() => {
    window.localStorage.clear()
    document.head.innerHTML = '<meta name="color-scheme" content="light dark" />'
    Object.defineProperty(window, 'matchMedia', {
      writable: true,
      value: vi.fn().mockImplementation(() => ({
        matches: false,
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
      })),
    })
  })

  it('toggles from system light to dark, then clears override back to system on second toggle', () => {
    render(
      <ColorSchemeProvider>
        <Probe />
      </ColorSchemeProvider>,
    )

    const meta = document.querySelector('meta[name="color-scheme"]')
    expect(screen.getByTestId('pref').textContent).toBe('system')
    expect(screen.getByTestId('resolved').textContent).toBe('light')
    expect(meta?.getAttribute('content')).toBe('light dark')

    act(() => {
      fireEvent.click(screen.getByRole('button', { name: 'toggle' }))
    })
    expect(screen.getByTestId('pref').textContent).toBe('dark')
    expect(screen.getByTestId('resolved').textContent).toBe('dark')
    expect(window.localStorage.getItem('color-scheme')).toBe('dark')
    expect(meta?.getAttribute('content')).toBe('dark')

    // Second toggle matches OS (light) -> removes localStorage override instead of pinning light
    act(() => {
      fireEvent.click(screen.getByRole('button', { name: 'toggle' }))
    })
    expect(screen.getByTestId('pref').textContent).toBe('system')
    expect(screen.getByTestId('resolved').textContent).toBe('light')
    expect(window.localStorage.getItem('color-scheme')).toBeNull()
    expect(meta?.getAttribute('content')).toBe('light dark')
  })
})
