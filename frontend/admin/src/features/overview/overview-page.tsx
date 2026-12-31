import { useState } from 'react'
import { Link } from 'react-router'
import { useQuery } from '@tanstack/react-query'
import { AlertTriangle, PlayCircle, RefreshCw, ShieldAlert } from 'lucide-react'
import { PageHeader } from '@/components/common/page-header'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { SegmentedControl } from '@/components/common/segmented-control'
import { StatusBadge } from '@/components/common/status-badge'
import { Button } from '@/components/ui/button'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import {
  AssistantLeaderboardCard,
  OperationalPulseCard,
} from '@/features/overview/overview-bottom-row'
import { ModelEfficiencyCard, ToolSecurityCard } from '@/features/overview/overview-breakdowns'
import { OverviewKpiStrip } from '@/features/overview/overview-kpi-strip'
import { OverviewTimeseriesCockpit } from '@/features/overview/overview-timeseries-cockpit'
import { ReadinessChecklist } from '@/features/overview/readiness-checklist'
import { useUrlFilters } from '@/hooks/use-url-filters'
import { adminApi } from '@/lib/api/admin'
import { queryKeys } from '@/lib/api/query-keys'

type TimeRangeKey = '24h' | '7d' | '30d'
type PollOption = 'off' | '15000' | '30000' | '60000'

const RANGE_HOURS: Record<TimeRangeKey, number> = {
  '24h': 24,
  '7d': 24 * 7,
  '30d': 24 * 30,
}

const RANGE_OPTIONS: Array<{ value: TimeRangeKey; label: string }> = [
  { value: '24h', label: '近 24 小时' },
  { value: '7d', label: '近 7 天' },
  { value: '30d', label: '近 30 天' },
]

const OVERVIEW_DEFAULTS = { range: '24h' }

export function OverviewPage() {
  const { values, setFilters } = useUrlFilters(OVERVIEW_DEFAULTS)
  const [pollInterval, setPollInterval] = useState<PollOption>('off')

  const range: TimeRangeKey =
    values.range === '7d' || values.range === '30d' ? values.range : '24h'
  const windowHours = RANGE_HOURS[range]

  const { data, isLoading, isFetching, isError, error, refetch } = useQuery({
    queryKey: queryKeys.overview.byRange(range),
    queryFn: () => {
      const now = new Date()
      const from = new Date(now.getTime() - windowHours * 3600 * 1000)
      return adminApi.getOverview({ from: from.toISOString(), to: now.toISOString() })
    },
    staleTime: 15_000,
    refetchInterval: pollInterval === 'off' ? false : Number(pollInterval),
    refetchIntervalInBackground: false,
  })

  const op = data?.operational

  // Surface an actionable attention banner only when there are genuine operational incidents.
  const attentionItems: Array<{ label: string; to: string }> = []
  if ((op?.pendingApprovals ?? 0) > 0) {
    attentionItems.push({
      label: `${op!.pendingApprovals} 条敏感工具待用户审批`,
      to: '/tool-calls?tab=approvals',
    })
  }
  if ((op?.forceStoppedRuns ?? 0) > 0) {
    attentionItems.push({
      label: `${op!.forceStoppedRuns} 次运行超步强停`,
      to: '/runs?status=force_stopped',
    })
  }
  if ((op?.frozenCreditAccounts ?? 0) > 0) {
    attentionItems.push({
      label: `${op!.frozenCreditAccounts} 个额度账户已冻结`,
      to: '/credits?status=frozen',
    })
  }
  if ((data?.failedRequests ?? 0) > 0) {
    attentionItems.push({
      label: `周期内 ${data!.failedRequests} 次模型请求失败`,
      to: '/audit-logs',
    })
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      {/* L0 Command Header */}
      <PageHeader
        title="运营总览"
        badge={
          <div className="flex flex-wrap items-center gap-1.5">
            {data?.analyticsSource === 'disabled' ? (
              <StatusBadge label="遥测未开启" tone="warning" />
            ) : data?.analyticsSource === 'degraded' ? (
              <StatusBadge label="遥测降级" tone="destructive" />
            ) : null}
            {(op?.runningRuns ?? 0) > 0 ? (
              <Link to="/runs?status=running">
                <span className="inline-flex items-center gap-1.5 rounded-full bg-(--status-info-bg) px-2.5 py-0.5 text-xs font-medium tabular-nums text-(--status-info-fg)">
                  <PlayCircle className="size-3" strokeWidth={2} aria-hidden="true" />
                  {op!.runningRuns} 运行中
                </span>
              </Link>
            ) : null}
            {(op?.pendingApprovals ?? 0) > 0 ? (
              <Link to="/tool-calls?tab=approvals">
                <span className="inline-flex items-center gap-1.5 rounded-full bg-(--status-warning-bg) px-2.5 py-0.5 text-xs font-medium tabular-nums text-(--status-warning-fg)">
                  <ShieldAlert className="size-3" strokeWidth={2} aria-hidden="true" />
                  {op!.pendingApprovals} 待审批
                </span>
              </Link>
            ) : null}
          </div>
        }
        actions={
          <>
            <SegmentedControl
              ariaLabel="选择统计时间范围"
              value={range}
              onValueChange={(next) => setFilters({ range: next })}
              options={RANGE_OPTIONS}
            />
            <Select
              value={pollInterval}
              onValueChange={(v) => {
                if (v) setPollInterval(v as PollOption)
              }}
            >
              <SelectTrigger
                aria-label="设置自动刷新频率"
                className="h-8 w-28 rounded-[10px] bg-card text-xs shadow-(--shadow-control)"
              >
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="off">手动刷新</SelectItem>
                <SelectItem value="15000">每 15 秒</SelectItem>
                <SelectItem value="30000">每 30 秒</SelectItem>
                <SelectItem value="60000">每 60 秒</SelectItem>
              </SelectContent>
            </Select>
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={isFetching}
              onClick={() => void refetch()}
            >
              <RefreshCw
                className={`size-3.5 ${isFetching ? 'animate-spin' : ''}`}
                strokeWidth={1.75}
              />
              刷新
            </Button>
          </>
        }
      />

      {isError ? <QueryErrorCard error={error} onRetry={() => void refetch()} /> : null}

      <ReadinessChecklist />

      {/* L1 Conditional Action-Required Attention Strip */}
      {!isLoading && attentionItems.length > 0 ? (
        <div
          role="status"
          className="flex flex-wrap items-center justify-between gap-3 rounded-[14px] bg-(--status-warning-bg) px-4 py-2.5 text-xs"
        >
          <div className="flex flex-wrap items-center gap-2 text-(--status-warning-fg)">
            <AlertTriangle className="size-4 shrink-0" strokeWidth={2} aria-hidden="true" />
            <span className="font-semibold">需要关注：</span>
            {attentionItems.map((item, idx) => (
              <span key={item.to} className="inline-flex items-center gap-2">
                {idx > 0 ? <span aria-hidden="true">·</span> : null}
                <Link to={item.to} className="font-medium underline-offset-2 hover:underline">
                  {item.label}
                </Link>
              </span>
            ))}
          </div>
        </div>
      ) : null}

      {/* L2 North-Star KPI Strip with Sparklines & PoP Delta */}
      <OverviewKpiStrip data={data} isLoading={isLoading} windowHours={windowHours} />

      {/* L3 Full-Width Multi-Perspective Time-Series Cockpit */}
      <OverviewTimeseriesCockpit
        data={data}
        isLoading={isLoading}
        range={range}
        windowHours={windowHours}
      />

      {/* L4 Model Efficiency Matrix & Tool Security Funnel */}
      <section aria-label="模型效能与工具风控分析" className="grid gap-4 xl:grid-cols-2">
        <ModelEfficiencyCard models={data?.modelBreakdowns ?? []} isLoading={isLoading} />
        <ToolSecurityCard
          tools={data?.toolBreakdowns ?? []}
          funnel={data?.reviewFunnel}
          isLoading={isLoading}
        />
      </section>

      {/* L5 Enriched Leaderboard & Operational Pulse */}
      <section aria-label="消耗排行与平台底盘" className="grid gap-4 lg:grid-cols-12">
        <AssistantLeaderboardCard
          assistants={data?.assistantBreakdowns ?? []}
          isLoading={isLoading}
        />
        <OperationalPulseCard
          operational={op}
          errors={data?.errorBreakdowns ?? []}
          alerts={data?.recentAlerts ?? []}
          isLoading={isLoading}
        />
      </section>
    </div>
  )
}
