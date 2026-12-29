import { Radii } from '@yuki/core';
import {
  createContext,
  useContext,
  type CSSProperties,
  type MouseEventHandler,
  type ReactNode,
} from 'react';
import { cn } from '@/lib/cn.ts';

type TopBarAppearance = 'floating' | 'bar';
const TopBarAppearanceContext = createContext<TopBarAppearance>('floating');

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
  const appearance = useContext(TopBarAppearanceContext);

  if (appearance === 'bar' && tone !== 'dark') {
    return (
      <button
        type="button"
        onClick={onClick}
        disabled={disabled}
        aria-label={ariaLabel}
        className={cn(
          'yuki-pressable yuki-touch-target flex size-[36px] shrink-0 items-center justify-center rounded-[10px] border-0 bg-transparent transition-colors hover:bg-[var(--fill-subtle)] disabled:opacity-45',
          className,
        )}
      >
        {children}
      </button>
    );
  }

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
  /** When embedded inside an outer wrapper (e.g. ChatRoom top overlay), stays in normal flow */
  embedded?: boolean;
  /** Kept for API compatibility; navigation rail owns the sidebar toggle */
  showSidebarToggle?: boolean;
  /** Semantic heading level for string center title (defaults to h1; pass 'span' if page renders its own h1) */
  headingLevel?: 'h1' | 'span';
  className?: string;
}

/**
 * Unified translucent 56px top bar shared identically across wide (>= 840px) and narrow (< 840px) viewports:
 * inline title, borderless monochrome action buttons, safe-area inset handling, and zero stacked floating orbs.
 */
export function FloatingTopBar({
  left,
  center,
  right,
  embedded = false,
  headingLevel = 'h1',
  className,
}: FloatingTopBarProps) {
  const TitleTag = headingLevel;
  const isMinimalCornerOnly = !left && !center;

  return (
    <TopBarAppearanceContext.Provider value="bar">
      <header
        className={cn(
          'yuki-window-drag yuki-topbar-clearance pointer-events-auto flex w-full shrink-0 items-center justify-between gap-2.5 pr-[max(12px,env(safe-area-inset-right,12px))] pl-[max(12px,env(safe-area-inset-left,12px))]',
          isMinimalCornerOnly ? 'bg-transparent' : 'yuki-topbar',
          embedded ? 'relative' : 'absolute inset-x-0 top-0 z-20',
          className,
        )}
        style={{
          paddingTop: 'env(safe-area-inset-top, 0px)',
          minHeight: 'calc(56px + env(safe-area-inset-top, 0px))',
        }}
      >
        <div className="flex h-[56px] min-w-0 flex-1 items-center gap-1.5">
          {left ? <div className="flex shrink-0 items-center gap-1">{left}</div> : null}

          {typeof center === 'string' ? (
            <TitleTag
              className={cn(
                'm-0 min-w-0 truncate text-[16px] font-semibold tracking-[-0.2px] text-[var(--text-primary)]',
                !left ? 'pl-1' : '',
              )}
            >
              {center}
            </TitleTag>
          ) : center ? (
            <div className="flex min-w-0 flex-1 items-center">{center}</div>
          ) : null}
        </div>

        {right ? (
          <div className="flex h-[56px] shrink-0 items-center justify-end gap-1">{right}</div>
        ) : null}
      </header>
    </TopBarAppearanceContext.Provider>
  );
}
