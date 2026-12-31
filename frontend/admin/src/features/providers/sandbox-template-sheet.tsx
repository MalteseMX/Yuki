import { useCallback, useEffect, useRef, useState } from 'react'
import {
  AlertCircle,
  CheckCircle2,
  Hammer,
  Loader2,
  RefreshCw,
  Terminal,
} from 'lucide-react'
import { toast } from 'sonner'
import { FormField } from '@/components/common/form-field'
import { StatusBadge } from '@/components/common/status-badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { adminApi } from '@/lib/api/admin'
import { getErrorMessage } from '@/lib/api/error-map'
import { formatDateTime } from '@/lib/formatters/labels'
import type {
  ProviderView,
  SandboxTemplateBuildStatusView,
  SandboxTemplateStatusView,
} from '@/lib/types/admin'
import { useAuth } from '@/stores/auth-context'

interface SandboxTemplateSheetProps {
  open: boolean
  provider: ProviderView | null
  autoBuildIfMissing: boolean
  onOpenChange: (open: boolean) => void
}

function isTerminalStatus(status: string): boolean {
  const s = status.toLowerCase()
  return s === 'ready' || s === 'error' || s === 'failed'
}

function delay(ms: number): Promise<void> {
  return new Promise((resolve) => {
    window.setTimeout(resolve, ms)
  })
}

function renderStatusBadge(
  checking: boolean,
  status: SandboxTemplateStatusView | null,
  activeBuild: SandboxTemplateBuildStatusView | null,
) {
  if (checking && !activeBuild) {
    return <StatusBadge label="检测中" tone="default" />
  }
  const effective = (activeBuild?.status || status?.buildStatus || '').toLowerCase()
  if (effective === 'ready') {
    return <StatusBadge label="已就绪" tone="success" />
  }
  if (effective === 'building' || effective === 'waiting') {
    return <StatusBadge label={effective === 'waiting' ? '排队中' : '构建中'} tone="default" />
  }
  if (effective === 'error' || effective === 'failed') {
    return <StatusBadge label="构建失败" tone="destructive" />
  }
  if (status && !status.exists) {
    return <StatusBadge label="模板不存在" tone="warning" />
  }
  return <StatusBadge label="未检测" tone="outline" />
}

export function SandboxTemplateSheet({
  open,
  provider,
  autoBuildIfMissing,
  onOpenChange,
}: SandboxTemplateSheetProps) {
  const { canWrite } = useAuth()
  const [checking, setChecking] = useState(false)
  const [building, setBuilding] = useState(false)
  const [templateStatus, setTemplateStatus] = useState<SandboxTemplateStatusView | null>(null)
  const [activeBuild, setActiveBuild] = useState<SandboxTemplateBuildStatusView | null>(null)
  const [errorMsg, setErrorMsg] = useState('')
  const [registryUsername, setRegistryUsername] = useState('')
  const [registryPassword, setRegistryPassword] = useState('')
  const runSeqRef = useRef(0)

  const pollUntilDone = useCallback(
    async (runSeq: number, providerId: string, templateId: string, buildId: string) => {
      while (runSeqRef.current === runSeq) {
        try {
          const res = await adminApi.getSandboxTemplateBuildStatus(providerId, buildId, templateId)
          if (runSeqRef.current !== runSeq) return
          setActiveBuild(res)
          if (isTerminalStatus(res.status)) {
            setBuilding(false)
            if (res.status.toLowerCase() === 'ready') {
              toast.success(`沙箱模板「${templateId}」构建完成，已可立即使用`)
              const refreshed = await adminApi.checkSandboxTemplate(providerId).catch(() => null)
              if (runSeqRef.current === runSeq && refreshed) {
                setTemplateStatus(refreshed)
              }
            } else {
              toast.error(`沙箱模板构建失败：${res.reason || '请查看下方构建日志'}`)
            }
            return
          }
        } catch (err) {
          if (runSeqRef.current !== runSeq) return
          setBuilding(false)
          setErrorMsg(getErrorMessage(err))
          return
        }
        await delay(2500)
      }
    },
    [],
  )

  const triggerBuild = useCallback(
    async (targetProvider: ProviderView, force: boolean) => {
      const runSeq = ++runSeqRef.current
      setErrorMsg('')
      setBuilding(true)
      try {
        const ref = await adminApi.buildSandboxTemplate(targetProvider.id, {
          force,
          registryUsername: registryUsername.trim() || undefined,
          registryPassword: registryPassword.trim() || undefined,
        })
        if (runSeqRef.current !== runSeq) return
        toast.info(`已触发 E2B 沙箱模板构建（${ref.templateId}）`)
        setActiveBuild({
          templateId: ref.templateId,
          buildId: ref.buildId,
          status: 'building',
          reason: '',
          logEntries: [
            {
              timestamp: Date.now(),
              level: 'info',
              message: `已提交构建任务 buildId=${ref.buildId}，基础镜像：${ref.fromImage}`,
              source: 'yuki',
            },
          ],
        })
        await delay(2000)
        if (runSeqRef.current !== runSeq) return
        await pollUntilDone(runSeq, targetProvider.id, ref.templateId, ref.buildId)
      } catch (err) {
        if (runSeqRef.current !== runSeq) return
        setBuilding(false)
        const msg = getErrorMessage(err)
        setErrorMsg(msg)
        toast.error(msg)
      }
    },
    [pollUntilDone, registryPassword, registryUsername],
  )

  const executeCheck = useCallback(
    async (targetProvider: ProviderView, shouldAutoBuild: boolean) => {
      const runSeq = ++runSeqRef.current
      setErrorMsg('')
      setActiveBuild(null)
      setChecking(true)
      try {
        const status = await adminApi.checkSandboxTemplate(targetProvider.id)
        if (runSeqRef.current !== runSeq) return
        setTemplateStatus(status)
        setChecking(false)

        const st = (status.buildStatus || '').toLowerCase()
        if (status.exists && (st === 'building' || st === 'waiting') && status.buildId) {
          setBuilding(true)
          await pollUntilDone(runSeq, targetProvider.id, status.templateId, status.buildId)
          return
        }
        if ((!status.exists || st === 'error') && shouldAutoBuild && canWrite) {
          await triggerBuild(targetProvider, false)
        }
      } catch (err) {
        if (runSeqRef.current !== runSeq) return
        setChecking(false)
        setErrorMsg(getErrorMessage(err))
      }
    },
    [canWrite, pollUntilDone, triggerBuild],
  )

  useEffect(() => {
    if (!open || !provider) {
      runSeqRef.current += 1
      return
    }
    const timer = window.setTimeout(() => {
      void executeCheck(provider, autoBuildIfMissing)
    }, 0)
    return () => {
      window.clearTimeout(timer)
      runSeqRef.current += 1
    }
  }, [open, provider, autoBuildIfMissing, executeCheck])

  const customSourceImage =
    typeof provider?.extraConfig?.sourceImage === 'string'
      ? provider.extraConfig.sourceImage.trim()
      : ''

  return (
    <Sheet open={open} onOpenChange={onOpenChange}>
      <SheetContent className="flex flex-col sm:max-w-xl">
        <SheetHeader>
          <SheetTitle className="flex items-center gap-2">
            沙箱镜像模板检测与构建
            {renderStatusBadge(checking, templateStatus, activeBuild)}
          </SheetTitle>
          <SheetDescription>
            {provider
              ? `服务商「${provider.name}」· 默认基于 debian:bookworm-slim 在 E2B 云端构建（零 GHCR 占用）。`
              : '检测并构建 E2B 浏览器沙箱模板。'}
          </SheetDescription>
        </SheetHeader>

        <div className="flex-1 space-y-4 overflow-y-auto px-6 py-4">
          {errorMsg ? (
            <div className="flex items-start gap-2.5 rounded-[12px] border border-(--status-danger-fg)/30 bg-(--status-danger-bg) px-3.5 py-3 text-xs text-(--status-danger-fg)">
              <AlertCircle className="mt-0.5 size-4 shrink-0" />
              <div className="break-all">{errorMsg}</div>
            </div>
          ) : null}

          {checking ? (
            <div className="flex items-center gap-2.5 rounded-[14px] bg-(--bg-grouped) px-4 py-4 text-sm text-muted-foreground">
              <Loader2 className="size-4 animate-spin" />
              正在向 E2B 检测沙箱模板状态…
            </div>
          ) : templateStatus ? (
            <div className="space-y-2.5 rounded-[14px] bg-(--bg-grouped) p-4 text-xs">
              <div className="flex items-center justify-between">
                <span className="text-muted-foreground">目标模板</span>
                <span className="font-mono font-medium text-foreground">
                  {templateStatus.templateId}
                </span>
              </div>
              <div className="flex items-center justify-between">
                <span className="text-muted-foreground">规格配置</span>
                <span className="tabular-nums text-foreground">
                  {templateStatus.cpuCount} vCPU · {templateStatus.memoryMb} MB RAM
                </span>
              </div>
              <div className="flex items-center justify-between">
                <span className="text-muted-foreground">构建来源</span>
                <span className="max-w-72 truncate font-mono text-foreground">
                  {templateStatus.sourceImage
                    ? `自定义镜像：${templateStatus.sourceImage}`
                    : 'debian:bookworm-slim + Release 静态二进制'}
                </span>
              </div>
              {templateStatus.updatedAt ? (
                <div className="flex items-center justify-between">
                  <span className="text-muted-foreground">最近更新</span>
                  <span className="tabular-nums text-foreground">
                    {formatDateTime(templateStatus.updatedAt)}
                  </span>
                </div>
              ) : null}
              {!templateStatus.exists && !building ? (
                <div className="mt-2 rounded-[10px] bg-(--status-warning-bg) px-3 py-2 text-(--status-warning-fg)">
                  E2B 账号中尚未找到模板「{templateStatus.templateId}」。点击下方「立即构建模板」即可由 E2B 云端自动构建（约 2–3 分钟）。
                </div>
              ) : null}
              {templateStatus.exists &&
              templateStatus.buildStatus.toLowerCase() === 'ready' &&
              !building ? (
                <div className="mt-2 flex items-center gap-2 rounded-[10px] bg-(--status-success-bg) px-3 py-2 text-(--status-success-fg)">
                  <CheckCircle2 className="size-4 shrink-0" />
                  模板已就绪，启用该服务商后助手即可直接启动浏览器沙箱。
                </div>
              ) : null}
            </div>
          ) : null}

          {customSourceImage && canWrite ? (
            <div className="space-y-2.5 rounded-[14px] border border-(--separator)/70 p-3.5">
              <div className="text-xs font-medium text-foreground">
                私有镜像仓库凭据（可选，仅在拉取私有自定义镜像时填写）
              </div>
              <div className="grid gap-2.5 sm:grid-cols-2">
                <FormField htmlFor="sandbox-reg-user" label="仓库用户名">
                  <Input
                    id="sandbox-reg-user"
                    autoComplete="off"
                    placeholder="留空则按公开镜像拉取"
                    value={registryUsername}
                    onChange={(e) => setRegistryUsername(e.target.value)}
                  />
                </FormField>
                <FormField htmlFor="sandbox-reg-pass" label="仓库密码 / PAT">
                  <Input
                    id="sandbox-reg-pass"
                    type="password"
                    autoComplete="off"
                    placeholder="仅本次构建透传，不落库"
                    value={registryPassword}
                    onChange={(e) => setRegistryPassword(e.target.value)}
                  />
                </FormField>
              </div>
            </div>
          ) : null}

          {activeBuild ? (
            <div className="space-y-2">
              <div className="flex items-center justify-between text-xs">
                <span className="flex items-center gap-1.5 font-medium text-foreground">
                  <Terminal className="size-3.5" />
                  E2B 云端构建日志
                </span>
                <span className="font-mono text-[11px] text-muted-foreground">
                  Build #{activeBuild.buildId.slice(0, 8)}
                </span>
              </div>
              {activeBuild.reason ? (
                <div className="rounded-[10px] bg-(--status-danger-bg) px-3 py-2 text-xs text-(--status-danger-fg)">
                  {activeBuild.reason}
                </div>
              ) : null}
              <div className="max-h-72 overflow-y-auto rounded-[12px] bg-neutral-950 p-3 font-mono text-[11px] leading-relaxed text-neutral-100">
                {activeBuild.logEntries.length === 0 ? (
                  <div className="text-neutral-400">正在等待 E2B 构建机输出日志…</div>
                ) : (
                  activeBuild.logEntries.map((entry, idx) => (
                    <div
                      key={`${entry.timestamp}-${idx}`}
                      className={
                        entry.level === 'error'
                          ? 'text-red-400'
                          : entry.level === 'warn'
                            ? 'text-amber-300'
                            : 'text-neutral-200'
                      }
                    >
                      {entry.message}
                    </div>
                  ))
                )}
              </div>
            </div>
          ) : null}
        </div>

        <SheetFooter className="gap-2">
          <Button
            type="button"
            variant="outline"
            disabled={checking || building || !provider}
            onClick={() => {
              if (provider) void executeCheck(provider, false)
            }}
          >
            <RefreshCw className={`size-3.5 ${checking ? 'animate-spin' : ''}`} />
            重新检测
          </Button>
          {canWrite && provider ? (
            <Button
              type="button"
              disabled={checking || building}
              onClick={() => {
                const force = Boolean(
                  templateStatus?.exists &&
                    templateStatus.buildStatus.toLowerCase() === 'ready',
                )
                void triggerBuild(provider, force)
              }}
            >
              {building ? (
                <Loader2 className="size-3.5 animate-spin" />
              ) : (
                <Hammer className="size-3.5" />
              )}
              {building
                ? '正在构建…'
                : templateStatus?.exists &&
                    templateStatus.buildStatus.toLowerCase() === 'ready'
                  ? '强制重建模板'
                  : '立即构建模板'}
            </Button>
          ) : null}
        </SheetFooter>
      </SheetContent>
    </Sheet>
  )
}
