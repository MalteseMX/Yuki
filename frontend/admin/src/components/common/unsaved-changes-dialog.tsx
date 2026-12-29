import type { Blocker } from 'react-router'
import { ConfirmDialog } from '@/components/common/confirm-dialog'

interface UnsavedChangesDialogProps {
  blocker: Blocker
}

export function UnsavedChangesDialog({ blocker }: UnsavedChangesDialogProps) {
  return (
    <ConfirmDialog
      open={blocker.state === 'blocked'}
      onOpenChange={(open) => {
        if (!open && blocker.state === 'blocked') {
          blocker.reset()
        }
      }}
      title="放弃未保存的修改？"
      description="当前页面存在尚未保存的变更，离开后这些修改将被丢弃。"
      confirmLabel="放弃并离开"
      cancelLabel="继续编辑"
      destructive
      onConfirm={() => {
        if (blocker.state === 'blocked') {
          blocker.proceed()
        }
      }}
    />
  )
}
