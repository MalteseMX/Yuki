import { useEffect, useRef } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Loader2 } from 'lucide-react'
import { toast } from 'sonner'
import { z } from 'zod'
import { FormField } from '@/components/common/form-field'
import { SegmentedControl } from '@/components/common/segmented-control'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import { formatUsdMicros } from '@/lib/formatters/labels'
import type { AdminCreditAccountSummary } from '@/lib/types/admin'

const adjustSchema = z.object({
  direction: z.enum(['grant', 'deduct']),
  amountUsd: z
    .string()
    .trim()
    .refine((v) => {
      const n = Number.parseFloat(v)
      return Number.isFinite(n) && n > 0 && n <= 100_000
    }, '请输入大于 0 且不超过 100,000 的美元金额'),
  reason: z.string().trim().min(1, '请填写本次调账原因').max(200, '调账原因不能超过 200 字'),
})

type AdjustFormValues = z.infer<typeof adjustSchema>

interface CreditAdjustDialogProps {
  account: AdminCreditAccountSummary | null
  onClose: () => void
}

/**
 * Locks a single idempotencyKey per unique adjustment intent so retrying after a network timeout
 * never double-credits or double-deducts the user's ledger.
 */
export function CreditAdjustDialog({ account, onClose }: CreditAdjustDialogProps) {
  const queryClient = useQueryClient()
  const intentKeyRef = useRef<{ signature: string; key: string } | null>(null)

  const form = useForm<AdjustFormValues>({
    resolver: zodResolver(adjustSchema),
    defaultValues: { direction: 'grant', amountUsd: '', reason: '' },
  })

  useEffect(() => {
    if (account) {
      form.reset({ direction: 'grant', amountUsd: '', reason: '' })
      intentKeyRef.current = null
    }
  }, [account, form])

  const adjustMutation = useMutation({
    mutationFn: (vars: {
      userId: string
      deltaUsdMicros: number
      reason: string
      idempotencyKey: string
    }) =>
      adminApi.adjustUserCredits(vars.userId, {
        idempotencyKey: vars.idempotencyKey,
        deltaUsdMicros: vars.deltaUsdMicros,
        reason: vars.reason,
      }),
    onSuccess: () => {
      intentKeyRef.current = null
      void queryClient.invalidateQueries({ queryKey: queryKeys.credits.all })
      void queryClient.invalidateQueries({ queryKey: queryKeys.users.all })
      void queryClient.invalidateQueries({ queryKey: queryKeys.overview.all })
      toast.success('额度调整已生效')
      onClose()
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const onSubmit = (values: AdjustFormValues) => {
    if (!account) return
    const micros = Math.round(Number.parseFloat(values.amountUsd) * 1_000_000)
    const signedMicros = values.direction === 'grant' ? micros : -micros
    const signature = `${account.userId}:${signedMicros}:${values.reason}`
    if (!intentKeyRef.current || intentKeyRef.current.signature !== signature) {
      intentKeyRef.current = { signature, key: crypto.randomUUID() }
    }
    adjustMutation.mutate({
      userId: account.userId,
      deltaUsdMicros: signedMicros,
      reason: values.reason,
      idempotencyKey: intentKeyRef.current.key,
    })
  }

  const direction = useWatch({ control: form.control, name: 'direction' })

  return (
    <Dialog
      open={Boolean(account)}
      onOpenChange={(open) => {
        if (!open) onClose()
      }}
    >
      <DialogContent>
        <DialogHeader>
          <DialogTitle>人工调整用户额度</DialogTitle>
          <DialogDescription>
            {account
              ? `${account.displayName || account.username}（当前可用 ${formatUsdMicros(account.availableUsdMicros)}）`
              : ''}
          </DialogDescription>
        </DialogHeader>

        <form onSubmit={form.handleSubmit(onSubmit)} className="space-y-4" noValidate>
          <Controller
            control={form.control}
            name="direction"
            render={({ field }) => (
              <SegmentedControl
                ariaLabel="选择调账方向"
                value={field.value}
                onValueChange={field.onChange}
                options={[
                  { value: 'grant', label: '发放额度 (+)' },
                  { value: 'deduct', label: '扣减额度 (-)' },
                ]}
              />
            )}
          />

          <FormField
            htmlFor="adjust-usd"
            label="金额（USD）"
            error={form.formState.errors.amountUsd?.message}
            required
          >
            <Input
              id="adjust-usd"
              type="text"
              inputMode="decimal"
              placeholder="例如 10.00"
              aria-invalid={Boolean(form.formState.errors.amountUsd)}
              {...form.register('amountUsd')}
            />
          </FormField>

          <FormField
            htmlFor="adjust-reason"
            label="调账原因（写入流水与审计）"
            error={form.formState.errors.reason?.message}
            required
          >
            <Input
              id="adjust-reason"
              placeholder="例如：活动赠送 / 异常账单补偿"
              aria-invalid={Boolean(form.formState.errors.reason)}
              {...form.register('reason')}
            />
          </FormField>

          <DialogFooter>
            <Button type="button" variant="outline" onClick={onClose}>
              取消
            </Button>
            <Button
              type="submit"
              variant={direction === 'deduct' ? 'destructive' : 'default'}
              disabled={adjustMutation.isPending}
            >
              {adjustMutation.isPending ? <Loader2 className="size-4 animate-spin" /> : null}
              {direction === 'deduct' ? '确认扣减' : '确认发放'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  )
}
