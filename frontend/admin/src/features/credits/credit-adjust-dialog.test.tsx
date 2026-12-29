import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { CreditAdjustDialog } from '@/features/credits/credit-adjust-dialog'
import { adminApi } from '@/lib/api/admin'
import type { AdminCreditAccountSummary } from '@/lib/types/admin'

const MOCK_ACCOUNT: AdminCreditAccountSummary = {
  userId: 'user-1',
  email: 'alice@example.com',
  username: 'alice',
  displayName: 'Alice',
  balanceUsdMicros: 10_000_000,
  reservedUsdMicros: 0,
  availableUsdMicros: 10_000_000,
  status: 'active',
  frozenReason: '',
  frozenAt: null,
  updatedAt: '2026-12-29T00:00:00Z',
}

describe('CreditAdjustDialog idempotencyKey protection', () => {
  it('reuses the exact same idempotencyKey when retrying a failed submission', async () => {
    const keys: string[] = []
    const spy = vi.spyOn(adminApi, 'adjustUserCredits').mockImplementation(async (_uid, payload) => {
      keys.push(payload.idempotencyKey)
      if (keys.length === 1) {
        throw new TypeError('network timeout')
      }
      return {}
    })

    const qc = new QueryClient()
    const onClose = vi.fn()
    render(
      <QueryClientProvider client={qc}>
        <CreditAdjustDialog account={MOCK_ACCOUNT} onClose={onClose} />
      </QueryClientProvider>,
    )

    fireEvent.change(screen.getByLabelText(/金额/), { target: { value: '12.50' } })
    fireEvent.change(screen.getByLabelText(/调账原因/), { target: { value: '异常补偿' } })

    const submitBtn = screen.getByRole('button', { name: '确认发放' })
    fireEvent.click(submitBtn)
    await waitFor(() => expect(keys).toHaveLength(1))

    // Retry the exact same adjustment after timeout
    fireEvent.click(submitBtn)
    await waitFor(() => expect(keys).toHaveLength(2))

    expect(keys[0]).toBe(keys[1])
    expect(onClose).toHaveBeenCalledTimes(1)
    spy.mockRestore()
  })
})
