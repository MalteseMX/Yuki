import { Radii } from '@yuki/core';
import { useEffect, useId, useRef, type ReactNode } from 'react';
import { MODAL_INNER_RADIUS, MODAL_PADDING } from '@/components/glass/modal-constants.ts';
import { cn } from '@/lib/cn.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export { MODAL_INNER_RADIUS, MODAL_PADDING };

interface GlassModalProps {
  visible: boolean;
  onClose: () => void;
  position?: 'center' | 'bottom';
  dismissible?: boolean;
  ariaLabel?: string;
  ariaLabelledBy?: string;
  ariaDescribedBy?: string;
  children: ReactNode;
}

function isOutsideDialog(e: PointerEvent | React.PointerEvent<HTMLDialogElement>, dialog: HTMLDialogElement): boolean {
  const rect = dialog.getBoundingClientRect();
  return e.clientX < rect.left || e.clientX > rect.right || e.clientY < rect.top || e.clientY > rect.bottom;
}

/**
 * 1:1 Web mirror of App's GlassModal built on native <dialog> top-layer.
 * Supports top-layer entry/exit transitions, backdrop light-dismiss (pointerdown + pointerup outside),
 * compact bottom-sheet anchoring with grabber pill, and WCAG accessible naming.
 */
export function GlassModal({
  visible,
  onClose,
  position = 'bottom',
  dismissible = true,
  ariaLabel,
  ariaLabelledBy,
  ariaDescribedBy,
  children,
}: GlassModalProps) {
  const ref = useRef<HTMLDialogElement>(null);
  const pressedOutsideRef = useRef(false);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;

    if (visible) {
      dialog.removeAttribute('data-closing');
      if (!dialog.open) {
        dialog.showModal();
      }
      return;
    }

    if (!dialog.open) return;

    const closeGracefully = async () => {
      dialog.setAttribute('data-closing', '');
      const animations = typeof dialog.getAnimations === 'function' ? dialog.getAnimations({ subtree: true }) : [];
      if (animations.length > 0) {
        await Promise.race([
          Promise.allSettled(animations.map((a) => a.finished)),
          new Promise((resolve) => setTimeout(resolve, 240)),
        ]);
      }
      if (!dialog.hasAttribute('data-closing')) return;
      dialog.removeAttribute('data-closing');
      if (dialog.open) dialog.close();
    };
    void closeGracefully();
  }, [visible]);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    const onCancel = (e: Event) => {
      e.preventDefault();
      if (dismissible) onClose();
    };
    dialog.addEventListener('cancel', onCancel);
    return () => dialog.removeEventListener('cancel', onCancel);
  }, [dismissible, onClose]);

  return (
    <dialog
      ref={ref}
      data-position={position}
      aria-label={ariaLabelledBy ? undefined : ariaLabel}
      aria-labelledby={ariaLabelledBy}
      aria-describedby={ariaDescribedBy}
      onPointerDown={(e) => {
        const dialog = ref.current;
        pressedOutsideRef.current = Boolean(dialog && isOutsideDialog(e, dialog));
      }}
      onPointerUp={(e) => {
        const dialog = ref.current;
        if (dismissible && pressedOutsideRef.current && dialog && isOutsideDialog(e, dialog)) {
          onClose();
        }
        pressedOutsideRef.current = false;
      }}
      className={cn(
        'yuki-glass-dialog w-full',
        position === 'center' ? 'max-w-[340px]' : 'max-w-[460px]',
      )}
    >
      <div
        className="yuki-glass-sheet w-full overflow-hidden"
        style={{ borderRadius: Radii.modal, padding: MODAL_PADDING }}
      >
        {position === 'bottom' ? (
          <div className="mb-3 flex justify-center sm:hidden" aria-hidden="true">
            <span className="h-[4px] w-[36px] rounded-full bg-[var(--fill-subtle)]" />
          </div>
        ) : null}
        {children}
      </div>
    </dialog>
  );
}

interface GlassConfirmModalProps {
  visible: boolean;
  title: string;
  message: string;
  confirmText?: string;
  cancelText?: string;
  danger?: boolean;
  loading?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}

export function GlassConfirmModal({
  visible,
  title,
  message,
  confirmText,
  cancelText,
  danger = true,
  loading = false,
  onConfirm,
  onCancel,
}: GlassConfirmModalProps) {
  const { t } = useAppTranslation();
  const titleId = useId();
  const descId = useId();

  return (
    <GlassModal
      visible={visible}
      onClose={onCancel}
      dismissible={!loading}
      position="center"
      ariaLabelledBy={titleId}
      ariaDescribedBy={descId}
    >
      <h1 id={titleId} className="mb-2 text-center text-[15.5px] font-bold text-[var(--text-primary)]">
        {title}
      </h1>
      <p id={descId} className="mb-5 text-center text-[13px] leading-[19px] text-[var(--text-secondary)]">
        {message}
      </p>
      <div className="flex gap-2.5">
        <button
          type="button"
          autoFocus={danger}
          onClick={onCancel}
          disabled={loading}
          className="yuki-pressable flex h-[46px] flex-1 items-center justify-center border-0 text-[13.5px] font-semibold text-[var(--text-primary)] disabled:opacity-50"
          style={{
            borderRadius: MODAL_INNER_RADIUS,
            backgroundColor: 'var(--fill-subtle)',
          }}
        >
          {cancelText ?? t('common.cancel')}
        </button>
        <button
          type="button"
          autoFocus={!danger}
          onClick={onConfirm}
          disabled={loading}
          className="yuki-pressable flex h-[46px] flex-1 items-center justify-center border-0 text-[13.5px] font-semibold text-white disabled:opacity-50"
          style={{
            borderRadius: MODAL_INNER_RADIUS,
            backgroundColor: danger ? 'var(--danger-fill)' : 'var(--accent-fill)',
          }}
        >
          {loading ? t('error.processing') : (confirmText ?? t('common.confirm'))}
        </button>
      </div>
    </GlassModal>
  );
}
