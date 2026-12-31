import { useQuery } from '@tanstack/react-query'
import { RefreshCw } from 'lucide-react'
import { PageHeader } from '@/components/common/page-header'
import { QueryErrorCard } from '@/components/common/query-error-card'
import { ReadonlyNotice } from '@/components/common/readonly-notice'
import { SegmentedControl } from '@/components/common/segmented-control'
import { Button } from '@/components/ui/button'
import { ModelsSection } from '@/features/providers/models-section'
import { PricesSection } from '@/features/providers/prices-section'
import { ProviderListSection } from '@/features/providers/provider-list-section'
import { RoleAssignmentBar } from '@/features/providers/role-assignment-bar'
import { useUrlFilters } from '@/hooks/use-url-filters'
import { adminApi } from '@/lib/api/admin'
import { queryKeys } from '@/lib/api/query-keys'
import { useAuth } from '@/stores/auth-context'

type CatalogTab = 'llm' | 'models' | 'search' | 'sandbox' | 'prices'
const TAB_DEFAULTS = { tab: 'llm' }

export function ProvidersPage() {
  const { isReadOnly } = useAuth()
  const { values, setFilters } = useUrlFilters(TAB_DEFAULTS)
  const activeTab: CatalogTab =
    values.tab === 'models' ||
    values.tab === 'search' ||
    values.tab === 'sandbox' ||
    values.tab === 'prices'
      ? values.tab
      : 'llm'

  const providersQuery = useQuery({
    queryKey: queryKeys.catalog.providers,
    queryFn: () => adminApi.listProviders(),
  })
  const modelsQuery = useQuery({
    queryKey: queryKeys.catalog.models,
    queryFn: () => adminApi.listModels(),
  })
  const pricesQuery = useQuery({
    queryKey: queryKeys.catalog.prices,
    queryFn: () => adminApi.listPrices({ limit: 100 }),
  })

  const allProviders = providersQuery.data?.items ?? []
  const llmProviders = allProviders.filter((p) => p.category === 'llm')
  const searchProviders = allProviders.filter((p) => p.category === 'search')
  const sandboxProviders = allProviders.filter((p) => p.category === 'sandbox')
  const models = modelsQuery.data?.items ?? []
  const prices = pricesQuery.data?.items ?? []

  const isFetching = providersQuery.isFetching || modelsQuery.isFetching || pricesQuery.isFetching

  const handleRefresh = () => {
    void providersQuery.refetch()
    void modelsQuery.refetch()
    void pricesQuery.refetch()
  }

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <PageHeader
        title="模型与服务商"
        actions={
          <>
            <SegmentedControl
              ariaLabel="切换服务商与模型目录分区"
              value={activeTab}
              onValueChange={(next) => setFilters({ tab: next })}
              options={[
                { value: 'llm', label: '模型服务商', count: llmProviders.length },
                { value: 'models', label: '模型目录', count: models.length },
                { value: 'search', label: '搜索服务商', count: searchProviders.length },
                { value: 'sandbox', label: '沙箱服务商', count: sandboxProviders.length },
                { value: 'prices', label: '计费价格', count: prices.length },
              ]}
            />
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={isFetching}
              onClick={handleRefresh}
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

      {isReadOnly ? <ReadonlyNotice /> : null}

      {providersQuery.isError ? (
        <QueryErrorCard error={providersQuery.error} onRetry={handleRefresh} />
      ) : null}

      {activeTab === 'llm' ? (
        <ProviderListSection
          category="llm"
          providers={llmProviders}
          isLoading={providersQuery.isLoading}
        />
      ) : activeTab === 'models' ? (
        <div className="space-y-4">
          <RoleAssignmentBar models={models} />
          <ModelsSection
            models={models}
            llmProviders={llmProviders}
            prices={prices}
            isLoading={modelsQuery.isLoading}
          />
        </div>
      ) : activeTab === 'search' ? (
        <ProviderListSection
          category="search"
          providers={searchProviders}
          isLoading={providersQuery.isLoading}
        />
      ) : activeTab === 'sandbox' ? (
        <ProviderListSection
          category="sandbox"
          providers={sandboxProviders}
          isLoading={providersQuery.isLoading}
        />
      ) : (
        <PricesSection prices={prices} models={models} isLoading={pricesQuery.isLoading} />
      )}
    </div>
  )
}
