import { describe, expect, it } from 'vitest'
import {
  buildModelMetadata,
  extractRoutingFields,
  formatRoutingSummary,
  modelSchema,
} from './model-schema'

describe('modelSchema', () => {
  it('accepts seeded embedding models whose maxOutputTokens is 0', () => {
    const parsed = modelSchema.safeParse({
      providerId: '01950000-0000-7000-8000-000000000001',
      modelId: 'qwen/qwen3-embedding-8b',
      displayName: 'qwen/qwen3-embedding-8b',
      modelType: 'embedding',
      maxInputTokens: 8191,
      maxOutputTokens: 0,
      embeddingDimensions: 1536,
      supportsReasoning: false,
      supportsVision: false,
      defaultReasoningEffort: 'none',
      isDefault: true,
      enabled: true,
      sortOrder: 20,
    })
    expect(parsed.success).toBe(true)
  })

  it('rejects chat models with maxOutputTokens below 256', () => {
    const parsed = modelSchema.safeParse({
      providerId: '01950000-0000-7000-8000-000000000001',
      modelId: 'gpt-6.3-astra',
      displayName: 'GPT-6.3 Astra',
      modelType: 'chat',
      maxInputTokens: 272000,
      maxOutputTokens: 0,
      embeddingDimensions: 0,
      supportsReasoning: true,
      supportsVision: true,
      defaultReasoningEffort: 'medium',
      isDefault: true,
      enabled: true,
      sortOrder: 10,
    })
    expect(parsed.success).toBe(false)
    if (!parsed.success) {
      expect(parsed.error.issues.some((i) => i.path.includes('maxOutputTokens'))).toBe(true)
    }
  })

  it('accepts chat models whose embeddingDimensions is 0', () => {
    const parsed = modelSchema.safeParse({
      providerId: '01950000-0000-7000-8000-000000000001',
      modelId: 'gpt-6.3-astra',
      displayName: 'GPT-6.3 Astra',
      modelType: 'chat',
      maxInputTokens: 272000,
      maxOutputTokens: 128000,
      embeddingDimensions: 0,
      supportsReasoning: true,
      supportsVision: true,
      defaultReasoningEffort: 'medium',
      isDefault: true,
      enabled: true,
      sortOrder: 10,
    })
    expect(parsed.success).toBe(true)
  })

  it('round-trips OpenRouter provider routing and preserves custom metadata keys', () => {
    const parsed = modelSchema.parse({
      providerId: '01950000-0000-7000-8000-000000000001',
      modelId: 'anthropic/claude-sonnet-4',
      displayName: 'Claude Sonnet 4',
      modelType: 'chat',
      maxInputTokens: 200000,
      maxOutputTokens: 64000,
      embeddingDimensions: 0,
      supportsReasoning: true,
      supportsVision: true,
      defaultReasoningEffort: 'medium',
      isDefault: false,
      enabled: true,
      sortOrder: 10,
      providerOnly: 'anthropic, google-vertex',
      providerOrder: 'anthropic, amazon-bedrock',
      providerIgnore: 'deepinfra',
      providerSort: 'throughput',
      providerQuantizations: 'bf16, fp8',
      providerAllowFallbacks: false,
      providerDenyDataCollection: true,
      providerZdr: true,
      extraMetadataJson: '{"groupLabel":"tier-a","extraBody":{"transforms":["middle-out"]}}',
    })

    const metadata = buildModelMetadata(parsed)
    expect(metadata).toEqual({
      groupLabel: 'tier-a',
      extraBody: { transforms: ['middle-out'] },
      provider: {
        only: ['anthropic', 'google-vertex'],
        order: ['anthropic', 'amazon-bedrock'],
        ignore: ['deepinfra'],
        sort: 'throughput',
        quantizations: ['bf16', 'fp8'],
        allow_fallbacks: false,
        data_collection: 'deny',
        zdr: true,
      },
    })

    const extracted = extractRoutingFields(metadata)
    expect(extracted.providerOnly).toBe('anthropic, google-vertex')
    expect(extracted.providerSort).toBe('throughput')
    expect(extracted.providerAllowFallbacks).toBe(false)
    expect(extracted.providerDenyDataCollection).toBe(true)
    expect(extracted.providerZdr).toBe(true)
    expect(JSON.parse(extracted.extraMetadataJson)).toEqual({
      groupLabel: 'tier-a',
      extraBody: { transforms: ['middle-out'] },
    })

    expect(formatRoutingSummary(metadata)).toEqual([
      '仅: anthropic, google-vertex',
      '排序: 高吞吐',
      'ZDR',
      '禁回退',
    ])
  })

  it('rejects non-object extraMetadataJson', () => {
    const parsed = modelSchema.safeParse({
      providerId: '01950000-0000-7000-8000-000000000001',
      modelId: 'anthropic/claude-sonnet-4',
      displayName: 'Claude Sonnet 4',
      modelType: 'chat',
      maxInputTokens: 200000,
      maxOutputTokens: 64000,
      embeddingDimensions: 0,
      supportsReasoning: true,
      supportsVision: true,
      defaultReasoningEffort: 'medium',
      isDefault: false,
      enabled: true,
      sortOrder: 10,
      extraMetadataJson: '[1, 2, 3]',
    })
    expect(parsed.success).toBe(false)
    if (!parsed.success) {
      expect(parsed.error.issues.some((i) => i.path.includes('extraMetadataJson'))).toBe(true)
    }
  })
})
