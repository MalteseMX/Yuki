import { Eye } from 'lucide-react'

export function ReadonlyNotice({ message }: { message?: string }) {
  return (
    <div
      role="status"
      className="flex items-center gap-2 rounded-[12px] bg-(--status-info-bg) px-3.5 py-2.5 text-[13px] text-(--status-info-fg)"
    >
      <Eye className="size-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
      <span>{message ?? '当前账号为只读审计角色，页面仅提供查看与排障能力，修改操作已禁用。'}</span>
    </div>
  )
}
