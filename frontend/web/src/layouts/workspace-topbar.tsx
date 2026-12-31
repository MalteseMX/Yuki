import { ArrowLeft, Menu, PanelLeftOpen } from 'lucide-react';
import type { ReactNode } from 'react';
import { Button } from '@/components/ui/button.tsx';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip.tsx';
import { useSplitShell } from '@/layouts/shell-utils.ts';
import { cn } from '@/lib/cn.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

interface WorkspaceTopBarProps {
  title?: ReactNode;
  subtitle?: string;
  left?: ReactNode;
  right?: ReactNode;
  actions?: ReactNode;
  onBack?: () => void;
  borderless?: boolean;
  className?: string;
}

export function WorkspaceTopBar({
  title,
  subtitle,
  left,
  right,
  actions,
  onBack,
  borderless = false,
  className,
}: WorkspaceTopBarProps) {
  const { t } = useAppTranslation();
  const shell = useSplitShell();
  const trailing = right ?? actions;

  const showExpandDesktop = Boolean(shell?.isRegular && shell.sidebarHidden);
  const showMobileMenu = Boolean(shell && !shell.isRegular && !onBack);

  return (
    <header
      className={cn(
        'yuki-window-drag yuki-topbar-clearance flex h-13 shrink-0 items-center justify-between gap-3 bg-(--bg) px-4 select-none',
        !borderless && 'border-b border-(--separator)/70',
        showExpandDesktop && 'yuki-macos-traffic-lights',
        className,
      )}
    >
      <div className="flex min-w-0 flex-1 items-center gap-2">
        {showExpandDesktop ? (
          <Tooltip>
            <TooltipTrigger
              render={
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  aria-label={t('common.toggleSidebar')}
                  onClick={shell?.toggleSidebar}
                  className="-ml-1 shrink-0 text-muted-foreground hover:text-foreground"
                />
              }
            >
              <PanelLeftOpen className="size-4" strokeWidth={1.75} aria-hidden="true" />
            </TooltipTrigger>
            <TooltipContent>{t('common.toggleSidebar')} (⌘\)</TooltipContent>
          </Tooltip>
        ) : null}

        {showMobileMenu ? (
          <Button
            type="button"
            variant="ghost"
            size="icon-sm"
            aria-label="Menu"
            onClick={shell?.openMobileSidebar}
            className="-ml-1 shrink-0 text-muted-foreground hover:text-foreground"
          >
            <Menu className="size-4" strokeWidth={1.75} aria-hidden="true" />
          </Button>
        ) : null}

        {onBack ? (
          <Button
            type="button"
            variant="ghost"
            size="icon-sm"
            aria-label={t('common.back')}
            onClick={onBack}
            className="-ml-1 shrink-0 text-muted-foreground hover:text-foreground"
          >
            <ArrowLeft className="size-4" strokeWidth={1.75} aria-hidden="true" />
          </Button>
        ) : null}

        {left}

        {typeof title === 'string' ? (
          <div className="flex min-w-0 items-center gap-2">
            <h1 className="m-0 truncate text-[15px] font-semibold tracking-[-0.015em] text-foreground">
              {title}
            </h1>
            {subtitle ? (
              <span className="tabular-nums shrink-0 rounded-full bg-(--accent-soft) px-2 py-0.5 text-[11px] font-medium text-(--accent)">
                {subtitle}
              </span>
            ) : null}
          </div>
        ) : (
          title
        )}
      </div>

      {trailing ? <div className="flex shrink-0 items-center gap-1.5">{trailing}</div> : null}
    </header>
  );
}
