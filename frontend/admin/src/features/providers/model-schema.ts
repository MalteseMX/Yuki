import { z } from 'zod'
import type { OpenRouterProviderRouting, ProviderModelMetadata } from '@/lib/types/admin'

export const modelSchema = z
  .object({
    providerId: z.string().min(1, '请选择所属服务商'),
    modelId: z.string().trim().min(1, '请填写上游模型 ID'),
    displayName: z.string().trim().optional().default(''),
    modelType: z.enum(['chat', 'embedding']),
    maxInputTokens: z.coerce.number().int().min(0),
    maxOutputTokens: z.coerce.number().int().min(0),
    embeddingDimensions: z.coerce.number().int().min(0),
    supportsReasoning: z.boolean(),
    supportsVision: z.boolean(),
    defaultReasoningEffort: z.string(),
    isDefault: z.boolean(),
    enabled: z.boolean(),
    sortOrder: z.coerce.number().int(),
    inputUsdPer1M: z.string().optional().default(''),
    cachedInputUsdPer1M: z.string().optional().default(''),
    outputUsdPer1M: z.string().optional().default(''),
    providerOnly: z.string().optional().default(''),
    providerOrder: z.string().optional().default(''),
    providerIgnore: z.string().optional().default(''),
    providerSort: z.enum(['', 'price', 'throughput', 'latency']).optional().default(''),
    providerQuantizations: z.string().optional().default(''),
    providerAllowFallbacks: z.boolean().optional().default(true),
    providerDenyDataCollection: z.boolean().optional().default(false),
    providerZdr: z.boolean().optional().default(false),
    extraMetadataJson: z.string().optional().default(''),
  })
  .superRefine((val, ctx) => {
    if (val.modelType === 'chat') {
      if (val.maxInputTokens < 1024) {
        ctx.addIssue({
          code: 'custom',
          path: ['maxInputTokens'],
          message: '最大输入须 ≥ 1024',
        })
      }
      if (val.maxOutputTokens < 256) {
        ctx.addIssue({
          code: 'custom',
          path: ['maxOutputTokens'],
          message: '最大输出须 ≥ 256',
        })
      }
    } else if (val.embeddingDimensions < 64 || val.embeddingDimensions > 8192) {
      ctx.addIssue({
        code: 'custom',
        path: ['embeddingDimensions'],
        message: '向量维度须在 64 至 8192 之间',
      })
    }

    for (const [field, label] of [
      ['inputUsdPer1M', '输入单价'],
      ['cachedInputUsdPer1M', '缓存单价'],
      ['outputUsdPer1M', '输出单价'],
    ] as const) {
      const raw = val[field]?.trim()
      if (raw) {
        const parsed = Number(raw)
        if (!Number.isFinite(parsed) || parsed < 0) {
          ctx.addIssue({
            code: 'custom',
            path: [field],
            message: `${label}须为 ≥ 0 的数字`,
          })
        }
      }
    }

    const rawMeta = val.extraMetadataJson?.trim()
    if (rawMeta) {
      try {
        const parsed: unknown = JSON.parse(rawMeta)
        if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
          ctx.addIssue({
            code: 'custom',
            path: ['extraMetadataJson'],
            message: 'Metadata 必须是 JSON 对象（例如 {"tags":["fast"]}）',
          })
        }
      } catch {
        ctx.addIssue({
          code: 'custom',
          path: ['extraMetadataJson'],
          message: 'Metadata JSON 格式不正确',
        })
      }
    }
  })

export type ModelFormInput = z.input<typeof modelSchema>
export type ModelFormValues = z.output<typeof modelSchema>

export function parseCsvSlugs(raw: string | undefined): string[] {
  if (!raw) return []
  const seen = new Set<string>()
  const out: string[] = []
  for (const part of raw.split(/[,，\n]/)) {
    const trimmed = part.trim()
    if (trimmed && !seen.has(trimmed)) {
      seen.add(trimmed)
      out.push(trimmed)
    }
  }
  return out
}

export function extractRoutingFields(metadata?: ProviderModelMetadata) {
  const provider =
    metadata?.provider && typeof metadata.provider === 'object' && !Array.isArray(metadata.provider)
      ? metadata.provider
      : undefined
  const rest: Record<string, unknown> = {}
  if (metadata && typeof metadata === 'object') {
    for (const [k, v] of Object.entries(metadata)) {
      if (k !== 'provider') {
        rest[k] = v
      }
    }
  }
  const sort =
    provider?.sort === 'price' || provider?.sort === 'throughput' || provider?.sort === 'latency'
      ? provider.sort
      : ''

  return {
    providerOnly: Array.isArray(provider?.only) ? provider.only.join(', ') : '',
    providerOrder: Array.isArray(provider?.order) ? provider.order.join(', ') : '',
    providerIgnore: Array.isArray(provider?.ignore) ? provider.ignore.join(', ') : '',
    providerSort: sort as '' | 'price' | 'throughput' | 'latency',
    providerQuantizations: Array.isArray(provider?.quantizations)
      ? provider.quantizations.join(', ')
      : '',
    providerAllowFallbacks: provider?.allow_fallbacks ?? true,
    providerDenyDataCollection: provider?.data_collection === 'deny',
    providerZdr: provider?.zdr === true,
    extraMetadataJson: Object.keys(rest).length > 0 ? JSON.stringify(rest, null, 2) : '',
  }
}

export function buildModelMetadata(values: ModelFormValues): ProviderModelMetadata {
  const base: ProviderModelMetadata = {}
  const rawExtra = values.extraMetadataJson?.trim()
  if (rawExtra) {
    const parsed = JSON.parse(rawExtra) as Record<string, unknown>
    for (const [k, v] of Object.entries(parsed)) {
      if (k !== 'provider') {
        base[k] = v
      }
    }
  }

  const provider: OpenRouterProviderRouting = {}
  const only = parseCsvSlugs(values.providerOnly)
  const order = parseCsvSlugs(values.providerOrder)
  const ignore = parseCsvSlugs(values.providerIgnore)
  const quantizations = parseCsvSlugs(values.providerQuantizations)

  if (only.length > 0) provider.only = only
  if (order.length > 0) provider.order = order
  if (ignore.length > 0) provider.ignore = ignore
  if (values.providerSort) provider.sort = values.providerSort
  if (quantizations.length > 0) provider.quantizations = quantizations
  if (values.providerAllowFallbacks === false) provider.allow_fallbacks = false
  if (values.providerDenyDataCollection) provider.data_collection = 'deny'
  if (values.providerZdr) provider.zdr = true

  if (Object.keys(provider).length > 0) {
    base.provider = provider
  }
  return base
}

export function formatRoutingSummary(metadata?: ProviderModelMetadata): string[] {
  const provider = metadata?.provider
  if (!provider || typeof provider !== 'object') return []
  const badges: string[] = []
  if (Array.isArray(provider.only) && provider.only.length > 0) {
    badges.push(`仅: ${provider.only.join(', ')}`)
  } else if (Array.isArray(provider.order) && provider.order.length > 0) {
    badges.push(`优先: ${provider.order.join(' → ')}`)
  }
  if (provider.sort) {
    const label =
      provider.sort === 'price'
        ? '最低价'
        : provider.sort === 'throughput'
          ? '高吞吐'
          : '低延迟'
    badges.push(`排序: ${label}`)
  }
  if (provider.zdr) badges.push('ZDR')
  if (provider.allow_fallbacks === false) badges.push('禁回退')
  return badges
}
