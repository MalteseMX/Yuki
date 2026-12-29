import {
  concentric,
  formatApprovalArguments,
  Radii,
  type ToolApproval,
} from '@yuki/core';
import { useState } from 'react';
import { BentoCard } from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const INNER_RADIUS = concentric(Radii.card, 14);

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
    <BentoCard padding={14} radius={Radii.card} className="mx-4 my-2">
      <div className="mb-2 flex items-center gap-2.5">
        <div
          className="flex size-8 shrink-0 items-center justify-center"
          style={{
            borderRadius: INNER_RADIUS,
            backgroundColor: 'var(--warning-soft)',
          }}
        >
          <AppIcon name="lock" size={16} color="var(--warning)" />
        </div>
        <div className="min-w-0 flex-1">
          <p className="truncate text-[13px] font-bold text-[var(--text-primary)]">
            {approval.toolName}
          </p>
          {summaryText ? (
            <p className="text-[11.5px] text-[var(--text-secondary)]">{summaryText}</p>
          ) : null}
        </div>
      </div>

      {formattedArgs ? (
        <pre
          className="mb-3 max-h-[120px] overflow-auto p-2.5 font-mono text-[11.5px] text-[var(--text-secondary)]"
          style={{
            borderRadius: INNER_RADIUS,
            backgroundColor: 'var(--fill-secondary)',
          }}
        >
          {formattedArgs}
        </pre>
      ) : null}

      <div className="flex gap-2.5">
        <button
          type="button"
          disabled={busy !== null}
          onClick={() => void run('rejected')}
          className="yuki-pressable flex h-[40px] flex-1 items-center justify-center border-0 text-[13px] font-semibold text-[var(--danger)] disabled:opacity-50"
          style={{
            borderRadius: INNER_RADIUS,
            backgroundColor: 'var(--danger-soft)',
          }}
        >
          {t('common.reject')}
        </button>
        <button
          type="button"
          disabled={busy !== null}
          onClick={() => void run('approved')}
          className="yuki-pressable flex h-[40px] flex-1 items-center justify-center border-0 text-[13px] font-semibold text-white disabled:opacity-50"
          style={{
            borderRadius: INNER_RADIUS,
            backgroundColor: 'var(--accent-fill)',
          }}
        >
          {t('common.approve')}
        </button>
      </div>
    </BentoCard>
  );
}
