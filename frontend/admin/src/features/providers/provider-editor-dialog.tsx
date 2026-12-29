import { useEffect, useState } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Eye, EyeOff, Loader2 } from 'lucide-react'
import { toast } from 'sonner'
import { z } from 'zod'
import { FormField } from '@/components/common/form-field'
import { Button } from '@/components/ui/button'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Switch } from '@/components/ui/switch'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import type { ProviderCategory, ProviderView } from '@/lib/types/admin'

const providerSchema = z.object({
  name: z.string().trim().min(1, '请填写服务商名称').max(80, '名称不能超过 80 字'),
  baseUrl: z
    .string()
    .trim()
    .url('请输入完整的服务接口地址（含 http:// 或 https://）'),
  apiKey: z.string(),
  clearApiKey: z.boolean(),
  weight: z.coerce.number().int().min(1, '权重须 ≥ 1').max(10_000),
  priority: z.coerce.number().int().min(0, '优先级须 ≥ 0').max(10_000),
  rpmLimit: z.coerce.number().int().min(0, 'RPM 限流须 ≥ 0'),
  tpmLimit: z.coerce.number().int().min(0, 'TPM 限流须 ≥ 0'),
  timeoutSeconds: z.coerce.number().int().min(5, '超时时间须 ≥ 5 秒').max(1800),
  cacheTtlSeconds: z.coerce.number().int().min(0).max(86_400),
  isDefault: z.boolean(),
  enabled: z.boolean(),
})

type ProviderFormInput = z.input<typeof providerSchema>
type ProviderFormValues = z.output<typeof providerSchema>

interface ProviderEditorDialogProps {
  open: boolean
  category: ProviderCategory
  editing: ProviderView | null
  isFirstInCategory: boolean
  onOpenChange: (open: boolean) => void
}

function defaultsFor(
  category: ProviderCategory,
  editing: ProviderView | null,
  isFirstInCategory: boolean,
): ProviderFormInput {
  if (editing) {
    return {
      name: editing.name,
      baseUrl: editing.baseUrl,
      apiKey: '',
      clearApiKey: false,
      weight: editing.weight,
      priority: editing.priority,
      rpmLimit: editing.rpmLimit,
      tpmLimit: editing.tpmLimit,
      timeoutSeconds:
        typeof editing.extraConfig?.timeoutSeconds === 'number'
          ? editing.extraConfig.timeoutSeconds
          : category === 'llm'
            ? 600
            : 30,
      cacheTtlSeconds:
        typeof editing.extraConfig?.cacheTtlSeconds === 'number'
          ? editing.extraConfig.cacheTtlSeconds
          : 600,
      isDefault: editing.isDefault,
      enabled: editing.enabled,
    }
  }
  return {
    name: '',
    baseUrl: category === 'llm' ? 'https://api.openai.com/v1' : 'https://api.tavily.com',
    apiKey: '',
    clearApiKey: false,
    weight: 100,
    priority: 10,
    rpmLimit: 0,
    tpmLimit: 0,
    timeoutSeconds: category === 'llm' ? 600 : 30,
    cacheTtlSeconds: 600,
    isDefault: isFirstInCategory,
    enabled: true,
  }
}

export function ProviderEditorDialog({
  open,
  category,
  editing,
  isFirstInCategory,
  onOpenChange,
}: ProviderEditorDialogProps) {
  const queryClient = useQueryClient()
  const [showKey, setShowKey] = useState(false)

  const form = useForm<ProviderFormInput, unknown, ProviderFormValues>({
    resolver: zodResolver(providerSchema),
    defaultValues: defaultsFor(category, editing, isFirstInCategory),
  })

  useEffect(() => {
    if (open) {
      form.reset(defaultsFor(category, editing, isFirstInCategory))
    }
  }, [open, category, editing, isFirstInCategory, form])

  const handleDialogOpenChange = (nextOpen: boolean) => {
    if (!nextOpen) {
      setShowKey(false)
    }
    onOpenChange(nextOpen)
  }

  const saveMutation = useMutation({
    mutationFn: (values: ProviderFormValues) => {
      const extraConfig =
        category === 'search'
          ? { timeoutSeconds: values.timeoutSeconds, cacheTtlSeconds: values.cacheTtlSeconds }
          : { timeoutSeconds: values.timeoutSeconds }

      if (editing) {
        return adminApi.updateProvider(editing.id, {
          name: values.name,
          baseUrl: values.baseUrl,
          apiKey: values.apiKey.trim() || undefined,
          clearApiKey: values.clearApiKey || undefined,
          weight: values.weight,
          priority: values.priority,
          rpmLimit: values.rpmLimit,
          tpmLimit: values.tpmLimit,
          extraConfig,
          isDefault: values.isDefault,
          enabled: values.enabled,
        })
      }
      return adminApi.createProvider({
        name: values.name,
        category,
        protocol: category === 'search' ? 'tavily' : 'openai_responses',
        baseUrl: values.baseUrl,
        apiKey: values.apiKey.trim() || undefined,
        weight: values.weight,
        priority: values.priority,
        rpmLimit: values.rpmLimit,
        tpmLimit: values.tpmLimit,
        extraConfig,
        isDefault: values.isDefault,
        enabled: values.enabled,
      })
    },
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.providers })
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.models })
      toast.success(editing ? '已更新服务商配置' : '已新增服务商')
      onOpenChange(false)
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const isLlm = category === 'llm'

  return (
    <Sheet open={open} onOpenChange={handleDialogOpenChange}>
      <SheetContent className="flex flex-col sm:max-w-lg">
        <SheetHeader>
          <SheetTitle>
            {editing
              ? `编辑${isLlm ? '模型' : '搜索'}服务商`
              : `新增${isLlm ? '模型' : '搜索'}服务商`}
          </SheetTitle>
          <SheetDescription>
            {isLlm
              ? '支持 OpenAI Responses 兼容协议，密钥将以 AES-GCM 加密存储。'
              : '配置 Tavily 联网检索服务商，供助手执行实时搜索。'}
          </SheetDescription>
        </SheetHeader>

        <form
          id="provider-editor-form"
          onSubmit={form.handleSubmit((data) => saveMutation.mutate(data))}
          className="flex-1 space-y-4 overflow-y-auto px-6 py-4"
          noValidate
        >
          <FormField
            htmlFor="provider-name"
            label="服务商名称"
            error={form.formState.errors.name?.message}
            required
          >
            <Input
              id="provider-name"
              placeholder={isLlm ? '例如：OpenAI 主线路' : '例如：Tavily 主密钥'}
              aria-invalid={Boolean(form.formState.errors.name)}
              {...form.register('name')}
            />
          </FormField>

          <FormField
            htmlFor="provider-base-url"
            label="接口地址（Base URL）"
            error={form.formState.errors.baseUrl?.message}
            required
          >
            <Input
              id="provider-base-url"
              type="url"
              spellCheck={false}
              placeholder={isLlm ? 'https://api.openai.com/v1' : 'https://api.tavily.com'}
              aria-invalid={Boolean(form.formState.errors.baseUrl)}
              {...form.register('baseUrl')}
            />
          </FormField>

          <FormField
            htmlFor="provider-key"
            label="API 密钥"
            hint={
              editing?.hasApiKey
                ? `已保存密钥（${editing.apiKeyHint || '已加密'}），留空则保持不变`
                : '服务端加密保存，前端不会回显明文'
            }
          >
            <div className="relative">
              <Input
                id="provider-key"
                type={showKey ? 'text' : 'password'}
                autoComplete="off"
                spellCheck={false}
                placeholder={editing?.hasApiKey ? '输入新密钥以替换' : '输入 API Key'}
                className="pr-10 font-mono"
                {...form.register('apiKey')}
              />
              <button
                type="button"
                aria-pressed={showKey}
                aria-label={showKey ? '隐藏 API 密钥' : '显示 API 密钥'}
                onClick={() => setShowKey((v) => !v)}
                className="absolute top-1/2 right-2.5 flex size-7 -translate-y-1/2 items-center justify-center rounded-md text-muted-foreground hover:text-foreground"
              >
                {showKey ? <EyeOff className="size-4" /> : <Eye className="size-4" />}
              </button>
            </div>
          </FormField>

          {editing?.hasApiKey ? (
            <div className="flex items-center justify-between rounded-[14px] bg-(--bg-grouped) px-4 py-3">
              <Label htmlFor="provider-clear-key" className="text-xs text-muted-foreground">
                清空当前已保存的 API 密钥
              </Label>
              <Controller
                control={form.control}
                name="clearApiKey"
                render={({ field }) => (
                  <Switch
                    id="provider-clear-key"
                    size="sm"
                    checked={field.value}
                    onCheckedChange={field.onChange}
                  />
                )}
              />
            </div>
          ) : null}

          <div className="grid grid-cols-2 gap-3">
            <FormField
              htmlFor="provider-priority"
              label="优先级（越小越先）"
              error={form.formState.errors.priority?.message}
            >
              <Input id="provider-priority" type="number" min={0} {...form.register('priority')} />
            </FormField>
            <FormField
              htmlFor="provider-weight"
              label="流量权重"
              error={form.formState.errors.weight?.message}
            >
              <Input id="provider-weight" type="number" min={1} {...form.register('weight')} />
            </FormField>
          </div>

          {isLlm ? (
            <div className="grid grid-cols-3 gap-3">
              <FormField
                htmlFor="provider-rpm"
                label="RPM 上限（0=不限）"
                error={form.formState.errors.rpmLimit?.message}
              >
                <Input id="provider-rpm" type="number" min={0} {...form.register('rpmLimit')} />
              </FormField>
              <FormField
                htmlFor="provider-tpm"
                label="TPM 上限（0=不限）"
                error={form.formState.errors.tpmLimit?.message}
              >
                <Input id="provider-tpm" type="number" min={0} {...form.register('tpmLimit')} />
              </FormField>
              <FormField
                htmlFor="provider-timeout"
                label="超时（秒）"
                error={form.formState.errors.timeoutSeconds?.message}
              >
                <Input
                  id="provider-timeout"
                  type="number"
                  min={5}
                  {...form.register('timeoutSeconds')}
                />
              </FormField>
            </div>
          ) : (
            <div className="grid grid-cols-2 gap-3">
              <FormField
                htmlFor="provider-timeout"
                label="请求超时（秒）"
                error={form.formState.errors.timeoutSeconds?.message}
              >
                <Input
                  id="provider-timeout"
                  type="number"
                  min={5}
                  {...form.register('timeoutSeconds')}
                />
              </FormField>
              <FormField
                htmlFor="provider-cache-ttl"
                label="结果缓存（秒）"
                error={form.formState.errors.cacheTtlSeconds?.message}
              >
                <Input
                  id="provider-cache-ttl"
                  type="number"
                  min={0}
                  {...form.register('cacheTtlSeconds')}
                />
              </FormField>
            </div>
          )}

          <div className="divide-y divide-(--separator)/70 overflow-hidden rounded-[14px] bg-(--bg-grouped)">
            <div className="flex items-center justify-between px-3.5 py-2.5">
              <Label htmlFor="provider-default" className="text-[13px]">
                设为默认线路
              </Label>
              <Controller
                control={form.control}
                name="isDefault"
                render={({ field }) => (
                  <Switch
                    id="provider-default"
                    size="sm"
                    checked={field.value}
                    onCheckedChange={field.onChange}
                  />
                )}
              />
            </div>
            <div className="flex items-center justify-between px-3.5 py-2.5">
              <Label htmlFor="provider-enabled" className="text-[13px]">
                立即启用
              </Label>
              <Controller
                control={form.control}
                name="enabled"
                render={({ field }) => (
                  <Switch
                    id="provider-enabled"
                    size="sm"
                    checked={field.value}
                    onCheckedChange={field.onChange}
                  />
                )}
              />
            </div>
          </div>

        </form>

        <SheetFooter>
          <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>
            取消
          </Button>
          <Button type="submit" form="provider-editor-form" disabled={saveMutation.isPending}>
            {saveMutation.isPending ? <Loader2 className="size-4 animate-spin" /> : null}
            {editing ? '保存修改' : '创建服务商'}
          </Button>
        </SheetFooter>
      </SheetContent>
    </Sheet>
  )
}
