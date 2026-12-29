import type { LucideIcon } from 'lucide-react'
import {
  Activity,
  Bot,
  Cpu,
  FileSearch,
  PlayCircle,
  ShieldAlert,
  SlidersHorizontal,
  Users,
  Wallet,
  Webhook,
  Wrench,
} from 'lucide-react'

export type NavGroup = '概览' | '账号与资产' | '助手与运行' | '安全与配置'

export interface NavItem {
  path: string
  label: string
  group: NavGroup
  keywords: string[]
  icon: LucideIcon
}

export const NAV_GROUPS: NavGroup[] = ['概览', '账号与资产', '助手与运行', '安全与配置']

export const NAV_ITEMS: NavItem[] = [
  {
    path: '/',
    label: '运营总览',
    group: '概览',
    keywords: ['overview', 'dashboard', 'metrics', '成本', '延迟', '统计'],
    icon: Activity,
  },
  {
    path: '/users',
    label: '用户与权限',
    group: '账号与资产',
    keywords: ['users', 'admins', 'rbac', '账号', '管理员', '停用'],
    icon: Users,
  },
  {
    path: '/credits',
    label: '额度与账务',
    group: '账号与资产',
    keywords: ['credits', 'billing', 'ledger', '余额', '调账', '冻结'],
    icon: Wallet,
  },
  {
    path: '/templates',
    label: '助手模板',
    group: '助手与运行',
    keywords: ['templates', 'assistant', 'prompt', '模板', '官方'],
    icon: Bot,
  },
  {
    path: '/runs',
    label: '运行记录',
    group: '助手与运行',
    keywords: ['runs', 'trace', 'workflow', '轨迹', '执行'],
    icon: PlayCircle,
  },
  {
    path: '/tool-calls',
    label: '工具审核',
    group: '助手与运行',
    keywords: ['tools', 'approvals', 'review', '审批', '拦截'],
    icon: Wrench,
  },
  {
    path: '/webhooks',
    label: '入站触发器',
    group: '助手与运行',
    keywords: ['webhooks', 'triggers', '回调'],
    icon: Webhook,
  },
  {
    path: '/providers',
    label: '模型与服务商',
    group: '安全与配置',
    keywords: ['providers', 'models', 'prices', 'tavily', 'openai', '价格'],
    icon: Cpu,
  },
  {
    path: '/settings',
    label: '系统参数',
    group: '安全与配置',
    keywords: ['settings', 'config', 'compact', '默认模型', '步数'],
    icon: SlidersHorizontal,
  },
  {
    path: '/risk-policies',
    label: '风控策略',
    group: '安全与配置',
    keywords: ['risk', 'policy', 'rules', 'avc', '规则'],
    icon: ShieldAlert,
  },
  {
    path: '/audit-logs',
    label: '安全审计',
    group: '安全与配置',
    keywords: ['audit', 'logs', 'security', '日志', '追溯'],
    icon: FileSearch,
  },
]

export function matchNavItem(pathname: string): NavItem {
  return (
    NAV_ITEMS.find((item) =>
      item.path === '/' ? pathname === '/' : pathname.startsWith(item.path),
    ) ?? NAV_ITEMS[0]
  )
}
