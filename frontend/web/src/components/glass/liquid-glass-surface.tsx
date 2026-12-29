import { Radii } from '@yuki/core';
import type { CSSProperties, MouseEventHandler, ReactNode } from 'react';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { useSplitShell } from '@/layouts/shell-utils.ts';
import { cn } from '@/lib/cn.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export type GlassVariant = 'island' | 'bento' | 'chip' | 'sheet';

interface LiquidGlassSurfaceProps {
  variant?: GlassVariant;
  radius?: number;
  floating?: boolean;
  tone?: 'auto' | 'dark';
  className?: string;
  style?: CSSProperties;
  children: ReactNode;
}

const VARIANT_RADIUS: Record<GlassVariant, number> = {
  island: Radii.island,
  bento: Radii.card,
  chip: Radii.pill,
  sheet: Radii.modal,
};

/**
 * 1:1 Web mirror of App's LiquidGlassSurface:
 * - Non-floating 'bento': borderless solid #FFFFFF / #1C1C1E card (Radii.card = 24px).
 * - Floating 'island' / 'chip' / 'sheet': borderless Liquid Glass with backdrop blur, subtle rim highlight, and diffused shadow.
 */
export function LiquidGlassSurface({
  variant = 'bento',
  radius,
  floating = false,
  tone = 'auto',
  className,
  style,
  children,
}: LiquidGlassSurfaceProps) {
  const borderRadius = radius ?? VARIANT_RADIUS[variant];

  if (!floating && variant === 'bento') {
    return (
      <div
        className={cn('overflow-hidden bg-[var(--card-surface)]', className)}
        style={{ borderRadius, ...style }}
      >
        {children}
      </div>
    );
  }

  const glassClass =
    variant === 'sheet'
      ? 'yuki-glass-sheet'
      : tone === 'dark'
        ? 'yuki-glass-island-dark'
        : 'yuki-glass-island';

  return (
    <div
      className={cn('overflow-hidden', glassClass, className)}
      style={{ borderRadius, ...style }}
    >
      {children}
    </div>
  );
}

interface BentoCardProps {
  children: ReactNode;
  onClick?: MouseEventHandler<HTMLButtonElement>;
  padding?: number;
  radius?: number;
  className?: string;
  contentClassName?: string;
  style?: CSSProperties;
}

/**
 * 1:1 Web mirror of App's BentoCard (borderless 24px solid card on canvasBase).
 */
export function BentoCard({
  children,
  onClick,
  padding = 14,
  radius = Radii.card,
  className,
  contentClassName,
  style,
}: BentoCardProps) {
  if (onClick) {
    return (
      <button
        type="button"
        onClick={onClick}
        className={cn(
          'yuki-pressable block w-full overflow-hidden border-0 bg-[var(--card-surface)] text-left',
          className,
        )}
        style={{ borderRadius: radius, ...style }}
      >
        <div className={contentClassName} style={{ padding }}>
          {children}
        </div>
      </button>
    );
  }

  return (
    <div
      className={cn('overflow-hidden bg-[var(--card-surface)]', className)}
      style={{ borderRadius: radius, ...style }}
    >
      <div className={contentClassName} style={{ padding }}>
        {children}
      </div>
    </div>
  );
}

interface FloatingNavCircleProps {
  onClick?: () => void;
  disabled?: boolean;
  ariaLabel: string;
  tone?: 'auto' | 'dark';
  size?: number;
  className?: string;
  children: ReactNode;
}

export function FloatingNavCircle({
  onClick,
  disabled,
  ariaLabel,
  tone = 'auto',
  size = 44,
  className,
  children,
}: FloatingNavCircleProps) {
  return (
    <button
      type="button"
      onClick={onClick}
      disabled={disabled}
      aria-label={ariaLabel}
      className={cn(
        'yuki-pressable yuki-touch-target flex shrink-0 items-center justify-center rounded-full border-0 disabled:opacity-45',
        tone === 'dark' ? 'yuki-glass-island-dark' : 'yuki-glass-island',
        className,
      )}
      style={{ width: size, height: size }}
    >
      {children}
    </button>
  );
}

interface FloatingTopBarProps {
  left?: ReactNode;
  center?: ReactNode;
  right?: ReactNode;
  withScrollEdge?: boolean;
  /** When embedded inside an outer fixed/absolute wrapper (e.g. ChatRoom top overlay), stays in normal flow */
  embedded?: boolean;
  /** Include desktop split-view sidebar toggle in the leading group automatically (never overlaps Back) */
  showSidebarToggle?: boolean;
  /** Semantic heading level for string center title (defaults to h1; pass 'span' if page renders its own h1) */
  headingLevel?: 'h1' | 'span';
  className?: string;
}

/**
 * 1:1 Web mirror of App's floating topOverlay (circular glass buttons + floating center pill).
 * Respects safe-area insets, keeps leading/trailing groups non-shrinking, constrains center content
 * cleanly down to 320px without ever overlapping side buttons, and integrates the desktop sidebar
 * toggle into the leading group.
 */
export function FloatingTopBar({
  left,
  center,
  right,
  withScrollEdge = true,
  embedded = false,
  showSidebarToggle = true,
  headingLevel = 'h1',
  className,
}: FloatingTopBarProps) {
  const splitShell = useSplitShell();
  const { t } = useAppTranslation();
  const renderSidebarBtn = Boolean(showSidebarToggle && splitShell?.isRegular);

  const TitleTag = headingLevel;

  return (
    <header
      className={cn(
        'pointer-events-none flex w-full items-center justify-between gap-2.5',
        embedded
          ? 'relative'
          : 'absolute inset-x-0 top-0 z-20 pt-[max(12px,env(safe-area-inset-top,12px))] pr-[max(16px,env(safe-area-inset-right,16px))] pb-3 pl-[max(16px,env(safe-area-inset-left,16px))]',
        !embedded && withScrollEdge ? 'yuki-scroll-edge-top' : '',
        className,
      )}
    >
      <div className="pointer-events-auto flex shrink-0 items-center justify-start gap-2">
        {renderSidebarBtn && splitShell ? (
          <FloatingNavCircle
            onClick={splitShell.toggleSidebar}
            ariaLabel={t('common.toggleSidebar')}
            size={44}
          >
            <AppIcon
              name="sidebar"
              size={18}
              color={splitShell.sidebarHidden ? 'var(--accent)' : 'var(--text-primary)'}
            />
          </FloatingNavCircle>
        ) : null}
        {left ?? (!renderSidebarBtn ? <div className="size-[44px]" aria-hidden="true" /> : null)}
      </div>

      <div className="pointer-events-auto flex min-w-0 flex-1 items-center justify-center">
        {typeof center === 'string' ? (
          <LiquidGlassSurface
            variant="island"
            radius={Radii.pill}
            floating
            className="flex h-[40px] max-w-full min-w-0 items-center justify-center px-[18px]"
          >
            <TitleTag className="m-0 truncate text-[15px] font-bold tracking-[-0.2px] text-[var(--text-primary)]">
              {center}
            </TitleTag>
          </LiquidGlassSurface>
        ) : (
          center
        )}
      </div>

      <div className="pointer-events-auto flex shrink-0 items-center justify-end gap-2">
        {right ?? <div className="size-[44px]" aria-hidden="true" />}
      </div>
    </header>
  );
}
