import { PageHeader } from '@/components/common/page-header'
import { ReadonlyNotice } from '@/components/common/readonly-notice'
import { SegmentedControl } from '@/components/common/segmented-control'
import { AdminsTab } from '@/features/users/admins-tab'
import { UsersTab } from '@/features/users/users-tab'
import { useUrlFilters } from '@/hooks/use-url-filters'
import { useAuth } from '@/stores/auth-context'

const TAB_DEFAULTS = { tab: 'users' }

export function UsersPage() {
  const { isReadOnly } = useAuth()
  const { values, setFilters } = useUrlFilters(TAB_DEFAULTS)
  const activeTab = values.tab === 'admins' ? 'admins' : 'users'

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <PageHeader
        title="用户与权限"
        actions={
          <SegmentedControl
            ariaLabel="切换用户或管理员视图"
            value={activeTab}
            onValueChange={(next) => setFilters({ tab: next })}
            options={[
              { value: 'users', label: '注册用户' },
              { value: 'admins', label: '后台管理员' },
            ]}
          />
        }
      />

      {isReadOnly ? <ReadonlyNotice /> : null}

      {activeTab === 'users' ? <UsersTab /> : <AdminsTab />}
    </div>
  )
}
