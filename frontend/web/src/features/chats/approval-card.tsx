import { formatApprovalArguments, type ToolApproval } from '@yuki/core';
import { Loader2, ShieldAlert } from 'lucide-react';
import { useState } from 'react';
import { Button } from '@/components/ui/button.tsx';
import { Card, CardContent } from '@/components/ui/card.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

interface ApprovalCardProps {
  approval: ToolApproval;
  onDecide: (decision: 'approved' | 'rejected') => Promise<void>;
}

export function ApprovalCard({ approval, onDecide }: ApprovalCardProps) {
  const { t } = useAppTranslation();
  const [busy, setBusy] = useState<'approved' | 'rejected' | null>(null);

  const run = async (decision: 'approved' | 'rejected') => {
    if (busy) return;
    setBusy(decision);
    try {
      await onDecide(decision);
    } finally {
      setBusy(null);
    }
  };

  const summaryText = approval.userSummary || approval.summary || approval.reason;
  const formattedArgs = formatApprovalArguments(approval);

  return (
    <Card className="mx-4 my-2.5 border border-(--separator)/80">
      <CardContent className="space-y-3 pt-4">
        <div className="flex items-start gap-2.5">
          <div className="flex size-8 shrink-0 items-center justify-center rounded-[10px] bg-(--status-warning-bg) text-(--status-warning-fg)">
            <ShieldAlert className="size-4" strokeWidth={1.75} aria-hidden="true" />
          </div>
          <div className="min-w-0 flex-1">
            <p className="truncate font-mono text-[13px] font-semibold text-foreground">
              {approval.toolName}
            </p>
            {summaryText ? (
              <p className="mt-0.5 text-[12px] text-muted-foreground">{summaryText}</p>
            ) : null}
          </div>
        </div>

        {formattedArgs ? (
          <pre className="max-h-[140px] overflow-auto rounded-[10px] bg-(--bg-2) p-3 font-mono text-[11.5px] leading-relaxed text-muted-foreground">
            {formattedArgs}
          </pre>
        ) : null}

        <div className="flex items-center justify-end gap-2">
          <Button
            type="button"
            variant="destructive"
            size="sm"
            disabled={busy !== null}
            onClick={() => void run('rejected')}
          >
            {busy === 'rejected' ? (
              <Loader2 className="size-3.5 animate-spin" aria-hidden="true" />
            ) : null}
            {t('common.reject')}
          </Button>
          <Button
            type="button"
            size="sm"
            disabled={busy !== null}
            onClick={() => void run('approved')}
          >
            {busy === 'approved' ? (
              <Loader2 className="size-3.5 animate-spin" aria-hidden="true" />
            ) : null}
            {t('common.approve')}
          </Button>
        </div>
      </CardContent>
    </Card>
  );
}
