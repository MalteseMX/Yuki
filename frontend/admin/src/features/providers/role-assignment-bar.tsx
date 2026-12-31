import { useMemo } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertCircle, CheckCircle2, Layers } from 'lucide-react'
import { toast } from 'sonner'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { queryKeys } from '@/lib/api/query-keys'
import type { ProviderModelView, SystemSettingsMap } from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

interface RoleAssignmentBarProps {
  models: ProviderModelView[]
}

const ROLE_SLOTS: ReadonlyArray<{
  key: 'defaultModel' | 'reviewerModel' | 'compactModel' | 'embeddingModel'
  label: string
  kind: 'chat' | 'embedding'
}> = [
  { key: 'defaultModel', label: '默认对话模型', kind: 'chat' },
  { key: 'reviewerModel', label: '高危审核模型', kind: 'chat' },
  { key: 'compactModel', label: '上下文摘要模型', kind: 'chat' },
  { key: 'embeddingModel', label: '记忆向量模型', kind: 'embedding' },
]

export function RoleAssignmentBar({ models }: RoleAssignmentBarProps) {
  const queryClient = useQueryClient()
  const { canWrite } = useAuth()

  const settingsQuery = useQuery({
    queryKey: queryKeys.settings.all,
    queryFn: () => adminApi.getSettings(),
  })

  const enabledChat = useMemo(
    () => models.filter((m) => m.modelType === 'chat' && m.enabled),
    [models],
  )
  const enabledEmbedding = useMemo(
    () => models.filter((m) => m.modelType === 'embedding' && m.enabled),
    [models],
  )

  const updateMutation = useMutation({
    mutationFn: (patch: Partial<SystemSettingsMap>) => adminApi.updateSettings(patch),
    onSuccess: (res) => {
      queryClient.setQueryData(queryKeys.settings.all, res)
      toast.success('角色默认模型已更新并热生效')
    },
    onError: (err) => toast.error(getErrorMessage(err)),
  })

  const settings = settingsQuery.data?.settings
  if (!settings) return null

  const chatIds = new Set(enabledChat.map((m) => m.modelId))
  const embIds = new Set(enabledEmbedding.map((m) => m.modelId))

  const allReady =
    Boolean(settings.defaultModel && chatIds.has(settings.defaultModel)) &&
    Boolean(settings.reviewerModel && chatIds.has(settings.reviewerModel)) &&
    Boolean(settings.compactModel && chatIds.has(settings.compactModel)) &&
    (enabledEmbedding.length === 0 || Boolean(settings.embeddingModel && embIds.has(settings.embeddingModel)))

  return (
    <Card>
      <CardHeader className="flex flex-row items-center justify-between gap-3 pb-3">
        <div className="space-y-0.5">
          <CardTitle className="flex items-center gap-2 text-[14px]">
            <Layers className="size-4 text-(--accent-text)" strokeWidth={1.75} />
            当前生效角色分配
            {allReady ? (
              <span className="inline-flex items-center gap-1 rounded-full bg-(--status-success-bg) px-2 py-0.5 text-[11px] font-medium text-(--status-success-fg)">
                <CheckCircle2 className="size-3" />
                已就绪
              </span>
            ) : (
              <span className="inline-flex items-center gap-1 rounded-full bg-(--status-warning-bg) px-2 py-0.5 text-[11px] font-medium text-(--status-warning-fg)">
                <AlertCircle className="size-3" />
                待分配
              </span>
            )}
          </CardTitle>
          <CardDescription className="text-xs">
            新增并启用首个对话或向量模型时会自动填补空缺槽位；也可在此直接切换各角色所用模型，修改立即热生效。
          </CardDescription>
        </div>
      </CardHeader>
      <CardContent>
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          {ROLE_SLOTS.map((slot) => {
            const currentVal = settings[slot.key] ?? ''
            const pool = slot.kind === 'chat' ? enabledChat : enabledEmbedding
            const poolIds = slot.kind === 'chat' ? chatIds : embIds
            const isMissing = !currentVal || !poolIds.has(currentVal)

            const options: Array<{ value: string; label: string }> = []
            const seen = new Set<string>()
            for (const m of pool) {
              if (seen.has(m.modelId)) continue
              seen.add(m.modelId)
              options.push({
                value: m.modelId,
                label: m.providerName ? `${m.displayName}（${m.providerName}）` : m.displayName,
              })
            }
            if (currentVal && !seen.has(currentVal)) {
              options.push({ value: currentVal, label: `${currentVal}（未启用）` })
            }

            return (
              <div key={slot.key} className="space-y-1.5">
                <div className="flex items-center justify-between text-xs">
                  <span className="font-medium text-foreground">{slot.label}</span>
                  {isMissing ? (
                    <span className="text-[11px] text-(--status-warning-fg)">未匹配</span>
                  ) : null}
                </div>
                <Select
                  value={currentVal}
                  disabled={!canWrite || updateMutation.isPending || options.length === 0}
                  onValueChange={(next) => {
                    if (next && next !== currentVal) {
                      updateMutation.mutate({ [slot.key]: next })
                    }
                  }}
                >
                  <SelectTrigger className="h-9 text-xs">
                    <SelectValue placeholder={pool.length === 0 ? '请先添加模型' : '选择模型'} />
                  </SelectTrigger>
                  <SelectContent>
                    {options.map((opt) => (
                      <SelectItem key={opt.value} value={opt.value}>
                        {opt.label}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>
            )
          })}
        </div>
      </CardContent>
    </Card>
  )
}
