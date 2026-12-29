import { concentric, Radii, type AppIconName } from '@yuki/core';
import {
  useId,
  useRef,
  type InputHTMLAttributes,
  type KeyboardEvent,
  type ReactNode,
  type TextareaHTMLAttributes,
} from 'react';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { cn } from '@/lib/cn.ts';

const DEFAULT_MODAL_FIELD_RADIUS = concentric(Radii.modal, 16);
const DEFAULT_SEGMENT_OUTER_RADIUS = concentric(Radii.card, 14);
const SEGMENT_PAD = 3;
const SEGMENT_GAP = 3;
const SEGMENT_HEIGHT = 36;

interface GroupedInputRowProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'onChange'> {
  label?: string;
  icon?: AppIconName;
  isLast?: boolean;
  multiline?: boolean;
  rows?: number;
  rightAccessory?: ReactNode;
  value: string;
  onChangeText: (text: string) => void;
  onSubmitEditing?: () => void;
}

/**
 * 1:1 Web mirror of App's GroupedInputRow inside BentoCard(padding=0):
 * Borderless flat form row with programmatic <label for="id"> binding and visible focus-within ring.
 */
export function GroupedInputRow({
  label,
  icon,
  isLast = false,
  multiline = false,
  rows = 3,
  rightAccessory,
  value,
  onChangeText,
  onSubmitEditing,
  className,
  id: providedId,
  ...rest
}: GroupedInputRowProps) {
  const generatedId = useId();
  const fieldId = providedId ?? generatedId;

  return (
    <div
      className={cn(
        'yuki-input-shell yuki-grouped-row w-full px-4 pt-3.5',
        multiline ? 'pb-3.5' : isLast ? 'pb-4' : 'pb-3',
      )}
    >
      {label ? (
        <label
          htmlFor={fieldId}
          className="mb-[5px] block text-[11.5px] font-semibold text-[var(--text-secondary)]"
        >
          {label}
        </label>
      ) : null}
      <div className={cn('flex gap-2.5', multiline ? 'items-start' : 'min-h-[32px] items-center')}>
        {icon ? (
          <div className={cn('shrink-0', multiline ? 'mt-1' : '')}>
            <AppIcon name={icon} size={18} color="var(--text-tertiary)" />
          </div>
        ) : null}
        {multiline ? (
          <textarea
            id={fieldId}
            rows={rows}
            value={value}
            onChange={(e) => onChangeText(e.target.value)}
            placeholder={rest.placeholder}
            disabled={rest.disabled}
            maxLength={rest.maxLength}
            aria-label={label ? undefined : rest['aria-label'] ?? rest.placeholder}
            className={cn(
              'min-h-[84px] w-full flex-1 resize-y border-0 bg-transparent text-[13.5px] leading-[19.5px] text-[var(--text-primary)] placeholder:text-[var(--text-tertiary)] focus:outline-none',
              className,
            )}
          />
        ) : (
          <input
            {...rest}
            id={fieldId}
            value={value}
            onChange={(e) => onChangeText(e.target.value)}
            aria-label={label ? undefined : rest['aria-label'] ?? rest.placeholder}
            onKeyDown={(e) => {
              rest.onKeyDown?.(e);
              if (
                e.key === 'Enter' &&
                !e.nativeEvent.isComposing &&
                e.keyCode !== 229 &&
                onSubmitEditing
              ) {
                e.preventDefault();
                onSubmitEditing();
              }
            }}
            className={cn(
              'h-[32px] w-full flex-1 border-0 bg-transparent text-[13.5px] text-[var(--text-primary)] placeholder:text-[var(--text-tertiary)] focus:outline-none',
              className,
            )}
          />
        )}
        {rightAccessory}
      </div>
    </div>
  );
}

interface GlassInputProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'onChange'> {
  label?: string;
  icon?: AppIconName;
  radius?: number;
  multiline?: boolean;
  rows?: number;
  value: string;
  onChangeText: (text: string) => void;
  textareaProps?: TextareaHTMLAttributes<HTMLTextAreaElement>;
}

/**
 * 1:1 Web mirror of App's GlassInput (borderless fillSecondary rounded input for modals).
 */
export function GlassInput({
  label,
  icon,
  radius = DEFAULT_MODAL_FIELD_RADIUS,
  multiline = false,
  rows = 3,
  value,
  onChangeText,
  className,
  id: providedId,
  ...rest
}: GlassInputProps) {
  const generatedId = useId();
  const fieldId = providedId ?? generatedId;

  return (
    <div className="flex w-full flex-col gap-1.5">
      {label ? (
        <label
          htmlFor={fieldId}
          className="ml-0.5 text-[12px] font-semibold text-[var(--text-secondary)]"
        >
          {label}
        </label>
      ) : null}
      <div
        className={cn(
          'yuki-input-shell yuki-field-ring flex w-full gap-2.5 overflow-hidden px-3.5',
          multiline ? 'items-start py-3' : 'min-h-[46px] items-center',
        )}
        style={{
          backgroundColor: 'var(--fill-secondary)',
          borderRadius: radius,
        }}
      >
        {icon ? <AppIcon name={icon} size={18} color="var(--text-tertiary)" /> : null}
        {multiline ? (
          <textarea
            id={fieldId}
            rows={rows}
            value={value}
            onChange={(e) => onChangeText(e.target.value)}
            placeholder={rest.placeholder}
            maxLength={rest.maxLength}
            disabled={rest.disabled}
            aria-label={label ? undefined : rest['aria-label'] ?? rest.placeholder}
            className={cn(
              'min-h-[78px] w-full flex-1 resize-y border-0 bg-transparent text-[13.5px] leading-[19.5px] text-[var(--text-primary)] placeholder:text-[var(--text-tertiary)] focus:outline-none',
              className,
            )}
          />
        ) : (
          <input
            {...rest}
            id={fieldId}
            value={value}
            onChange={(e) => onChangeText(e.target.value)}
            aria-label={label ? undefined : rest['aria-label'] ?? rest.placeholder}
            className={cn(
              'h-[46px] w-full flex-1 border-0 bg-transparent text-[13.5px] text-[var(--text-primary)] placeholder:text-[var(--text-tertiary)] focus:outline-none',
              className,
            )}
          />
        )}
      </div>
    </div>
  );
}

interface SegmentedOption<T extends string> {
  value: T;
  label: string;
}

interface SegmentedPillsProps<T extends string> {
  options: readonly SegmentedOption<T>[];
  value: T;
  onChange: (next: T) => void;
  outerRadius?: number;
  ariaLabel?: string;
}

/**
 * 1:1 Web mirror of App's SegmentedPills with sliding concentric thumb
 * and full WAI-ARIA radiogroup keyboard navigation (ArrowLeft / ArrowRight / Home / End).
 */
export function SegmentedPills<T extends string>({
  options,
  value,
  onChange,
  outerRadius = DEFAULT_SEGMENT_OUTER_RADIUS,
  ariaLabel,
}: SegmentedPillsProps<T>) {
  const innerRadius = concentric(outerRadius, SEGMENT_PAD);
  const count = Math.max(1, options.length);
  const activeIndex = Math.max(
    0,
    options.findIndex((o) => o.value === value),
  );
  const btnRefs = useRef<(HTMLButtonElement | null)[]>([]);

  const handleKeyDown = (e: KeyboardEvent<HTMLButtonElement>, idx: number) => {
    let nextIdx: number | null = null;
    if (e.key === 'ArrowRight' || e.key === 'ArrowDown') {
      nextIdx = (idx + 1) % options.length;
    } else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp') {
      nextIdx = (idx - 1 + options.length) % options.length;
    } else if (e.key === 'Home') {
      nextIdx = 0;
    } else if (e.key === 'End') {
      nextIdx = options.length - 1;
    }
    if (nextIdx === null) return;
    e.preventDefault();
    const target = options[nextIdx];
    if (target) {
      onChange(target.value);
      btnRefs.current[nextIdx]?.focus();
    }
  };

  return (
    <div
      role="radiogroup"
      aria-label={ariaLabel}
      className="relative grid w-full overflow-hidden select-none"
      style={{
        gridTemplateColumns: `repeat(${count}, minmax(0, 1fr))`,
        backgroundColor: 'var(--fill-subtle)',
        borderRadius: outerRadius,
        padding: SEGMENT_PAD,
        gap: SEGMENT_GAP,
      }}
    >
      <div
        aria-hidden="true"
        className="pointer-events-none absolute transition-transform duration-200 ease-[var(--ease-spring)]"
        style={{
          top: SEGMENT_PAD,
          left: SEGMENT_PAD,
          height: SEGMENT_HEIGHT,
          width: `calc((100% - ${SEGMENT_PAD * 2 + SEGMENT_GAP * (count - 1)}px) / ${count})`,
          borderRadius: innerRadius,
          backgroundColor: 'var(--card-surface)',
          boxShadow: '0 1px 3px rgba(0,0,0,0.10)',
          transform: `translateX(calc(${activeIndex} * (100% + ${SEGMENT_GAP}px)))`,
        }}
      />
      {options.map((opt, idx) => {
        const active = opt.value === value;
        return (
          <button
            key={opt.value}
            ref={(el) => {
              btnRefs.current[idx] = el;
            }}
            type="button"
            role="radio"
            aria-checked={active}
            tabIndex={active ? 0 : -1}
            onClick={() => {
              if (!active) onChange(opt.value);
            }}
            onKeyDown={(e) => handleKeyDown(e, idx)}
            className="relative z-10 flex items-center justify-center border-0 bg-transparent px-1 text-[12px] transition-colors"
            style={{
              height: SEGMENT_HEIGHT,
              color: active ? 'var(--text-primary)' : 'var(--text-secondary)',
              fontWeight: active ? 600 : 500,
            }}
          >
            <span className="truncate">{opt.label}</span>
          </button>
        );
      })}
    </div>
  );
}

interface AppleSwitchProps {
  checked: boolean;
  disabled?: boolean;
  onChange: (next: boolean) => void;
  ariaLabel?: string;
}

/**
 * 1:1 iOS Toggle Switch matching React Native Switch on Apple platforms.
 */
export function AppleSwitch({ checked, disabled = false, onChange, ariaLabel }: AppleSwitchProps) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={ariaLabel}
      disabled={disabled}
      onClick={(e) => {
        e.stopPropagation();
        if (!disabled) onChange(!checked);
      }}
      className="relative inline-flex h-[24px] w-[42px] shrink-0 items-center rounded-full border-0 p-[2px] transition-colors duration-200 disabled:opacity-50"
      style={{
        backgroundColor: checked ? 'var(--success-fill)' : 'var(--fill-subtle)',
      }}
    >
      <span
        className="block size-[20px] rounded-full bg-white shadow-[0_1px_4px_rgba(0,0,0,0.18)] transition-transform duration-200 ease-[var(--ease-spring)]"
        style={{
          transform: checked ? 'translateX(18px)' : 'translateX(0px)',
        }}
      />
    </button>
  );
}
