import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { DollarSign, Loader2, Plus } from 'lucide-react'
import { toast } from 'sonner'
import { z } from 'zod'
import { EmptyState } from '@/components/common/empty-state'
import { FormField } from '@/components/common/form-field'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Skeleton } from '@/components/ui/skeleton'
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import { formatDateTime, formatUsdPer1M } from '@/lib/formatters/labels'
import type { ModelPriceView, ProviderModelView } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

const priceSchema = z.object({
  modelName: z.string().trim().min(1, '请填写模型名称（须与上游模型 ID 一致）'),
  inputUsdPer1M: z.coerce.number().min(0, '单价须 ≥ 0'),
  cachedInputUsdPer1M: z.coerce.number().min(0, '单价须 ≥ 0'),
  outputUsdPer1M: z.coerce.number().min(0, '单价须 ≥ 0'),
})

type PriceFormInput = z.input<typeof priceSchema>
type PriceFormValues = z.output<typeof priceSchema>

interface PricesSectionProps {
  prices: ModelPriceView[]
  models?: ProviderModelView[]
  isLoading: boolean
}

export function PricesSection({ prices, models = [], isLoading }: PricesSectionProps) {
  const queryClient = useQueryClient()
  const { canWrite } = useAuth()
  const [dialogOpen, setDialogOpen] = useState(false)

  const form = useForm<PriceFormInput, unknown, PriceFormValues>({
    resolver: zodResolver(priceSchema),
    defaultValues: {
      modelName: '',
      inputUsdPer1M: 0,
      cachedInputUsdPer1M: 0,
      outputUsdPer1M: 0,
    },
  })

  const createMutation = useMutation({
    mutationFn: (values: PriceFormValues) =>
      adminApi.createPrice({
        modelName: values.modelName,
        inputMicrosPer1M: Math.round(values.inputUsdPer1M * 1_000_000),
        cachedInputMicrosPer1M: Math.round(values.cachedInputUsdPer1M * 1_000_000),
        outputMicrosPer1M: Math.round(values.outputUsdPer1M * 1_000_000),
      }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.prices })
      toast.success('已发布新的模型计费价格')
      setDialogOpen(false)
      form.reset()
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  return (
    <div className="space-y-4">
      {canWrite ? (
        <div className="flex justify-end">
          <Button type="button" size="sm" onClick={() => setDialogOpen(true)}>
            <Plus className="size-4" strokeWidth={1.75} />
            新增价格版本
          </Button>
        </div>
      ) : null}

      <Card flush>
        <CardContent className="p-0">
          {isLoading ? (
            <div className="space-y-2.5 p-5">
              <Skeleton className="h-11 w-full rounded-[10px]" />
              <Skeleton className="h-11 w-full rounded-[10px]" />
            </div>
          ) : prices.length === 0 ? (
            <EmptyState icon={<DollarSign className="size-5" />} title="暂无模型计费价格记录" />
          ) : (
            <Table caption="模型计费价格表">
              <TableHeader>
                <TableRow>
                  <TableHead>模型标识</TableHead>
                  <TableHead className="text-right">输入（/1M）</TableHead>
                  <TableHead className="text-right">缓存命中（/1M）</TableHead>
                  <TableHead className="text-right">输出（/1M）</TableHead>
                  <TableHead>生效时间</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {prices.map((price) => (
                  <TableRow key={price.id}>
                    <TableCell className="font-mono text-xs font-medium text-foreground">
                      {price.modelName}
                    </TableCell>
                    <TableCell className="text-right tabular-nums">
                      {formatUsdPer1M(price.inputMicrosPer1M)}
                    </TableCell>
                    <TableCell className="text-right tabular-nums text-muted-foreground">
                      {formatUsdPer1M(price.cachedInputMicrosPer1M)}
                    </TableCell>
                    <TableCell className="text-right font-medium tabular-nums">
                      {formatUsdPer1M(price.outputMicrosPer1M)}
                    </TableCell>
                    <TableCell className="text-xs tabular-nums text-muted-foreground">
                      {formatDateTime(price.effectiveFrom)}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      <Dialog
        open={dialogOpen}
        onOpenChange={(open) => {
          setDialogOpen(open)
          if (!open) form.reset()
        }}
      >
        <DialogContent>
          <DialogHeader>
            <DialogTitle>发布模型计费价格</DialogTitle>
            <DialogDescription>价格按每百万 Token 美元计费，发布后立即用于新调用核算。</DialogDescription>
          </DialogHeader>
          <form
            onSubmit={form.handleSubmit((data) => createMutation.mutate(data))}
            className="space-y-4"
            noValidate
          >
            <FormField
              htmlFor="price-model"
              label="模型标识"
              error={form.formState.errors.modelName?.message}
              required
            >
              {models.length > 0 ? (
                <div className="mb-2 flex flex-wrap gap-1.5">
                  {Array.from(new Set(models.map((m) => m.modelId))).map((mid) => (
                    <Button
                      key={mid}
                      type="button"
                      size="xs"
                      variant="outline"
                      className="font-mono text-[11px]"
                      onClick={() => form.setValue('modelName', mid, { shouldDirty: true })}
                    >
                      {mid}
                    </Button>
                  ))}
                </div>
              ) : null}
              <Input
                id="price-model"
                spellCheck={false}
                placeholder="选择上方已配模型或手动输入模型 ID"
                className="font-mono"
                {...form.register('modelName')}
              />
            </FormField>

            <div className="grid grid-cols-3 gap-3">
              <FormField
                htmlFor="price-in"
                label="输入（$/1M）"
                error={form.formState.errors.inputUsdPer1M?.message}
              >
                <Input
                  id="price-in"
                  type="number"
                  step="0.0001"
                  min={0}
                  {...form.register('inputUsdPer1M')}
                />
              </FormField>
              <FormField
                htmlFor="price-cached"
                label="缓存（$/1M）"
                error={form.formState.errors.cachedInputUsdPer1M?.message}
              >
                <Input
                  id="price-cached"
                  type="number"
                  step="0.0001"
                  min={0}
                  {...form.register('cachedInputUsdPer1M')}
                />
              </FormField>
              <FormField
                htmlFor="price-out"
                label="输出（$/1M）"
                error={form.formState.errors.outputUsdPer1M?.message}
              >
                <Input
                  id="price-out"
                  type="number"
                  step="0.0001"
                  min={0}
                  {...form.register('outputUsdPer1M')}
                />
              </FormField>
            </div>

            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setDialogOpen(false)}>
                取消
              </Button>
              <Button type="submit" disabled={createMutation.isPending}>
                {createMutation.isPending ? <Loader2 className="size-4 animate-spin" /> : null}
                发布价格
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </div>
  )
}
