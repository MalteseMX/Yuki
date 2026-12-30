import { z } from 'zod'

export const modelSchema = z
  .object({
    providerId: z.string().min(1, '请选择所属服务商'),
    modelId: z.string().trim().min(1, '请填写上游模型 ID'),
    displayName: z.string().trim().min(1, '请填写展示名称'),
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
  })

export type ModelFormInput = z.input<typeof modelSchema>
export type ModelFormValues = z.output<typeof modelSchema>
