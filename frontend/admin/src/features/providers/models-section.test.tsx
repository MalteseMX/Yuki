import { describe, expect, it } from 'vitest'
import { modelSchema } from './model-schema'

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
})
