import { useEffect, useState } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { ChevronDown, ChevronRight, Eye, EyeOff, Loader2 } from 'lucide-react'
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

const DEFAULT_DAEMON_DOWNLOAD_URL =
  'https://github.com/MalteseMX/Yuki/releases/download/sandbox-daemon/yuki-daemon-linux-amd64'

const LLM_PROVIDER_PRESETS = [
  { id: 'openrouter', label: 'OpenRouter', name: 'OpenRouter', baseUrl: 'https://openrouter.ai/api/v1' },
  { id: 'openai', label: 'OpenAI', name: 'OpenAI', baseUrl: 'https://api.openai.com/v1' },
  { id: 'deepseek', label: 'DeepSeek', name: 'DeepSeek', baseUrl: 'https://api.deepseek.com/v1' },
  { id: 'custom', label: '自定义', name: '', baseUrl: '' },
] as const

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
  templateId: z.string().trim().max(128, '模板名称不能超过 128 字符'),
  sandboxDomain: z.string().trim().max(128),
  cpuCount: z.coerce.number().int().min(1, 'CPU 须 ≥ 1 核').max(16, 'CPU 不能超过 16 核'),
  memoryMB: z.coerce.number().int().min(512, '内存须 ≥ 512 MB').max(32_768),
  sandboxTimeoutSeconds: z.coerce.number().int().min(60, '沙箱超时须 ≥ 60 秒').max(86_400),
  daemonDownloadUrl: z.string().trim().max(512),
  sourceImage: z.string().trim().max(512),
  proxyUrl: z.string().trim().max(512),
  allowPrivateNav: z.boolean(),
  autoBuildTemplateOnSave: z.boolean(),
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
  onSavedSandbox?: (provider: ProviderView, autoBuild: boolean) => void
}

function defaultsFor(
  category: ProviderCategory,
  editing: ProviderView | null,
  isFirstInCategory: boolean,
): ProviderFormInput {
  if (editing) {
    const extra = editing.extraConfig ?? {}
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
        typeof extra.timeoutSeconds === 'number'
          ? extra.timeoutSeconds
          : category === 'llm'
            ? 600
            : 30,
      cacheTtlSeconds: typeof extra.cacheTtlSeconds === 'number' ? extra.cacheTtlSeconds : 600,
      templateId:
        typeof extra.templateId === 'string' && extra.templateId.trim()
          ? extra.templateId
          : 'yuki-browser-v1',
      sandboxDomain:
        typeof extra.sandboxDomain === 'string' && extra.sandboxDomain.trim()
          ? extra.sandboxDomain
          : 'e2b.app',
      cpuCount: typeof extra.cpuCount === 'number' ? extra.cpuCount : 2,
      memoryMB: typeof extra.memoryMB === 'number' ? extra.memoryMB : 2048,
      sandboxTimeoutSeconds:
        typeof extra.sandboxTimeoutSeconds === 'number' ? extra.sandboxTimeoutSeconds : 900,
      daemonDownloadUrl:
        typeof extra.daemonDownloadUrl === 'string' && extra.daemonDownloadUrl.trim()
          ? extra.daemonDownloadUrl
          : DEFAULT_DAEMON_DOWNLOAD_URL,
      sourceImage: typeof extra.sourceImage === 'string' ? extra.sourceImage : '',
      proxyUrl: typeof extra.proxyUrl === 'string' ? extra.proxyUrl : '',
      allowPrivateNav: Boolean(extra.allowPrivateNav),
      autoBuildTemplateOnSave: true,
      isDefault: editing.isDefault,
      enabled: editing.enabled,
    }
  }
  return {
    name: category === 'sandbox' ? 'E2B' : '',
    baseUrl:
      category === 'llm'
        ? 'https://api.openai.com/v1'
        : category === 'sandbox'
          ? 'https://api.e2b.app'
          : 'https://api.tavily.com',
    apiKey: '',
    clearApiKey: false,
    weight: 100,
    priority: 10,
    rpmLimit: 0,
    tpmLimit: 0,
    timeoutSeconds: category === 'llm' ? 600 : 30,
    cacheTtlSeconds: 600,
    templateId: 'yuki-browser-v1',
    sandboxDomain: 'e2b.app',
    cpuCount: 2,
    memoryMB: 2048,
    sandboxTimeoutSeconds: 900,
    daemonDownloadUrl: DEFAULT_DAEMON_DOWNLOAD_URL,
    sourceImage: '',
    proxyUrl: '',
    allowPrivateNav: false,
    autoBuildTemplateOnSave: true,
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
  onSavedSandbox,
}: ProviderEditorDialogProps) {
  const queryClient = useQueryClient()
  const [showKey, setShowKey] = useState(false)
  const [showRoutingAdvanced, setShowRoutingAdvanced] = useState(false)
  const [showSandboxAdvanced, setShowSandboxAdvanced] = useState(false)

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
      setShowRoutingAdvanced(false)
      setShowSandboxAdvanced(false)
    }
    onOpenChange(nextOpen)
  }

  const saveMutation = useMutation({
    mutationFn: async (values: ProviderFormValues) => {
      const extraConfig =
        category === 'sandbox'
          ? {
              templateId: values.templateId.trim() || 'yuki-browser-v1',
              sandboxDomain: values.sandboxDomain.trim() || 'e2b.app',
              cpuCount: values.cpuCount,
              memoryMB: values.memoryMB,
              sandboxTimeoutSeconds: values.sandboxTimeoutSeconds,
              daemonDownloadUrl: values.daemonDownloadUrl.trim() || DEFAULT_DAEMON_DOWNLOAD_URL,
              sourceImage: values.sourceImage.trim(),
              proxyUrl: values.proxyUrl.trim(),
              allowPrivateNav: values.allowPrivateNav,
            }
          : category === 'search'
            ? { timeoutSeconds: values.timeoutSeconds, cacheTtlSeconds: values.cacheTtlSeconds }
            : { timeoutSeconds: values.timeoutSeconds }

      const saved = editing
        ? await adminApi.updateProvider(editing.id, {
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
        : await adminApi.createProvider({
            name: values.name,
            category,
            protocol:
              category === 'sandbox'
                ? 'e2b'
                : category === 'search'
                  ? 'tavily'
                  : 'openai_responses',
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

      return { saved, autoBuild: values.autoBuildTemplateOnSave }
    },
    onSuccess: ({ saved, autoBuild }) => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.providers })
      void queryClient.invalidateQueries({ queryKey: queryKeys.catalog.models })
      toast.success(editing ? '已更新服务商配置' : '已新增服务商')
      onOpenChange(false)
      if (category === 'sandbox' && saved.hasApiKey && autoBuild && onSavedSandbox) {
        onSavedSandbox(saved, true)
      }
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const isLlm = category === 'llm'
  const isSandbox = category === 'sandbox'
  const categoryLabel = isLlm ? '模型' : isSandbox ? '沙箱' : '搜索'

  return (
    <Sheet open={open} onOpenChange={handleDialogOpenChange}>
      <SheetContent className="flex flex-col sm:max-w-lg">
        <SheetHeader>
          <SheetTitle>
            {editing ? `编辑${categoryLabel}服务商` : `新增${categoryLabel}服务商`}
          </SheetTitle>
          <SheetDescription>
            {isLlm
              ? '支持 OpenAI Responses 兼容协议，密钥将以 AES-GCM 加密存储。'
              : isSandbox
                ? '配置 E2B 云端浏览器沙箱，保存后自动检测模板并在缺失时由 E2B 云端构建（无需配置环境变量、零 GHCR 占用）。'
                : '配置 Tavily 联网检索服务商，供助手执行实时搜索。'}
          </SheetDescription>
        </SheetHeader>

        <form
          id="provider-editor-form"
          onSubmit={form.handleSubmit((data) => saveMutation.mutate(data))}
          className="flex-1 space-y-4 overflow-y-auto px-6 py-4"
          noValidate
        >
          {isLlm && !editing ? (
            <div className="space-y-1.5">
              <p className="text-xs font-medium text-muted-foreground">快捷预设</p>
              <div className="flex flex-wrap gap-1.5">
                {LLM_PROVIDER_PRESETS.map((preset) => (
                  <Button
                    key={preset.id}
                    type="button"
                    size="xs"
                    variant="outline"
                    onClick={() => {
                      if (preset.name) {
                        form.setValue('name', preset.name, { shouldDirty: true })
                      }
                      if (preset.baseUrl) {
                        form.setValue('baseUrl', preset.baseUrl, { shouldDirty: true })
                      }
                    }}
                  >
                    {preset.label}
                  </Button>
                ))}
              </div>
            </div>
          ) : null}

          <FormField
            htmlFor="provider-name"
            label="服务商名称"
            error={form.formState.errors.name?.message}
            required
          >
            <Input
              id="provider-name"
              placeholder={
                isLlm ? '例如：OpenAI 主线路' : isSandbox ? '例如：E2B 主账号' : '例如：Tavily 主密钥'
              }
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
              placeholder={
                isLlm
                  ? 'https://api.openai.com/v1'
                  : isSandbox
                    ? 'https://api.e2b.app'
                    : 'https://api.tavily.com'
              }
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

          {isSandbox ? (
            <div className="space-y-3">
              <div className="grid grid-cols-2 gap-3">
                <FormField
                  htmlFor="sandbox-template-id"
                  label="沙箱模板名称"
                  error={form.formState.errors.templateId?.message}
                >
                  <Input
                    id="sandbox-template-id"
                    spellCheck={false}
                    className="font-mono"
                    placeholder="yuki-browser-v1"
                    {...form.register('templateId')}
                  />
                </FormField>
                <FormField
                  htmlFor="sandbox-domain"
                  label="沙箱域名"
                  error={form.formState.errors.sandboxDomain?.message}
                >
                  <Input
                    id="sandbox-domain"
                    spellCheck={false}
                    className="font-mono"
                    placeholder="e2b.app"
                    {...form.register('sandboxDomain')}
                  />
                </FormField>
              </div>
              <div className="grid grid-cols-3 gap-3">
                <FormField
                  htmlFor="sandbox-cpu"
                  label="CPU（核）"
                  error={form.formState.errors.cpuCount?.message}
                >
                  <Input id="sandbox-cpu" type="number" min={1} max={16} {...form.register('cpuCount')} />
                </FormField>
                <FormField
                  htmlFor="sandbox-memory"
                  label="内存（MB）"
                  error={form.formState.errors.memoryMB?.message}
                >
                  <Input
                    id="sandbox-memory"
                    type="number"
                    min={512}
                    step={256}
                    {...form.register('memoryMB')}
                  />
                </FormField>
                <FormField
                  htmlFor="sandbox-timeout"
                  label="空闲休眠（秒）"
                  error={form.formState.errors.sandboxTimeoutSeconds?.message}
                >
                  <Input
                    id="sandbox-timeout"
                    type="number"
                    min={60}
                    {...form.register('sandboxTimeoutSeconds')}
                  />
                </FormField>
              </div>

              <div className="rounded-[14px] border border-(--separator)/70">
                <button
                  type="button"
                  onClick={() => setShowSandboxAdvanced((v) => !v)}
                  className="flex w-full items-center justify-between px-3.5 py-2.5 text-left text-xs font-medium text-foreground"
                >
                  <span>高级构建与网络选项（零 GHCR 占用）</span>
                  {showSandboxAdvanced ? (
                    <ChevronDown className="size-4 text-muted-foreground" />
                  ) : (
                    <ChevronRight className="size-4 text-muted-foreground" />
                  )}
                </button>
                {showSandboxAdvanced ? (
                  <div className="space-y-3 border-t border-(--separator)/70 px-3.5 py-3">
                    <FormField
                      htmlFor="sandbox-daemon-url"
                      label="yuki-daemon 二进制下载地址"
                      hint="默认从 GitHub Releases 拉取约 8 MB 静态二进制，无需推送容器镜像到 GHCR"
                    >
                      <Input
                        id="sandbox-daemon-url"
                        spellCheck={false}
                        className="font-mono text-xs"
                        {...form.register('daemonDownloadUrl')}
                      />
                    </FormField>
                    <FormField
                      htmlFor="sandbox-source-image"
                      label="自定义预构建镜像（可选）"
                      hint="留空则由 E2B 从 debian:bookworm-slim 云端拼装并缓存；填入后直接 fromImage"
                    >
                      <Input
                        id="sandbox-source-image"
                        spellCheck={false}
                        className="font-mono text-xs"
                        placeholder="留空使用零 GHCR 云端构建"
                        {...form.register('sourceImage')}
                      />
                    </FormField>
                    <FormField htmlFor="sandbox-proxy" label="沙箱出口代理（可选）">
                      <Input
                        id="sandbox-proxy"
                        spellCheck={false}
                        className="font-mono text-xs"
                        placeholder="http://proxy.internal:8080"
                        {...form.register('proxyUrl')}
                      />
                    </FormField>
                    <div className="flex items-center justify-between rounded-[10px] bg-(--bg-grouped) px-3 py-2">
                      <Label htmlFor="sandbox-private-nav" className="text-xs text-muted-foreground">
                        允许浏览器访问内网 / 回环地址（仅限调试）
                      </Label>
                      <Controller
                        control={form.control}
                        name="allowPrivateNav"
                        render={({ field }) => (
                          <Switch
                            id="sandbox-private-nav"
                            size="sm"
                            checked={field.value}
                            onCheckedChange={field.onChange}
                          />
                        )}
                      />
                    </div>
                  </div>
                ) : null}
              </div>

              <div className="flex items-center justify-between rounded-[14px] bg-(--bg-grouped) px-3.5 py-2.5">
                <Label htmlFor="sandbox-autobuild" className="text-[13px]">
                  保存后检测沙箱模板，若不存在自动构建
                </Label>
                <Controller
                  control={form.control}
                  name="autoBuildTemplateOnSave"
                  render={({ field }) => (
                    <Switch
                      id="sandbox-autobuild"
                      size="sm"
                      checked={field.value}
                      onCheckedChange={field.onChange}
                    />
                  )}
                />
              </div>
            </div>
          ) : null}

          <div className="rounded-[14px] border border-(--separator)/70">
            <button
              type="button"
              onClick={() => setShowRoutingAdvanced((v) => !v)}
              className="flex w-full items-center justify-between px-3.5 py-2.5 text-left text-xs font-medium text-foreground"
            >
              <span>高级路由与限流（优先级 / 权重 / 超时）</span>
              {showRoutingAdvanced ? (
                <ChevronDown className="size-4 text-muted-foreground" />
              ) : (
                <ChevronRight className="size-4 text-muted-foreground" />
              )}
            </button>
            {showRoutingAdvanced ? (
              <div className="space-y-3 border-t border-(--separator)/70 px-3.5 py-3">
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
                      label="RPM 上限"
                      error={form.formState.errors.rpmLimit?.message}
                    >
                      <Input id="provider-rpm" type="number" min={0} {...form.register('rpmLimit')} />
                    </FormField>
                    <FormField
                      htmlFor="provider-tpm"
                      label="TPM 上限"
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
                ) : !isSandbox ? (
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
                ) : null}
              </div>
            ) : null}
          </div>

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
