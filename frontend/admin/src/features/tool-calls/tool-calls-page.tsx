import { PageHeader } from '@/components/common/page-header'
import { SegmentedControl } from '@/components/common/segmented-control'
import { ApprovalsTab } from '@/features/tool-calls/approvals-tab'
import { ToolCallsTab } from '@/features/tool-calls/tool-calls-tab'
import { useUrlFilters } from '@/hooks/use-url-filters'

const TAB_DEFAULTS = { tab: 'tool-calls' }

export function ToolCallsPage() {
  const { values, setFilters } = useUrlFilters(TAB_DEFAULTS)
  const activeTab = values.tab === 'approvals' ? 'approvals' : 'tool-calls'

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <PageHeader
        title="工具审核与审批"
        actions={
          <SegmentedControl
            ariaLabel="切换工具调用或敏感审批单视图"
            value={activeTab}
            onValueChange={(next) => setFilters({ tab: next })}
            options={[
              { value: 'tool-calls', label: '工具调用审核' },
              { value: 'approvals', label: '用户敏感审批单' },
            ]}
          />
        }
      />

      {activeTab === 'tool-calls' ? <ToolCallsTab /> : <ApprovalsTab />}
    </div>
  )
}
