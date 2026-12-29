import { concentric, Radii } from '@yuki/core';
import { useEffect, useRef, type ReactNode } from 'react';
import { cn } from '@/lib/cn.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export const MODAL_PADDING = 16;
export const MODAL_INNER_RADIUS = concentric(Radii.modal, MODAL_PADDING);

interface GlassModalProps {
  visible: boolean;
  onClose: () => void;
  position?: 'center' | 'bottom';
  dismissible?: boolean;
  children: ReactNode;
}

/**
 * 1:1 Web mirror of App's GlassModal built on native <dialog> top-layer.
 * Borderless 28px Liquid Glass sheet with concentric 12px inner controls.
 */
export function GlassModal({
  visible,
  onClose,
  position = 'bottom',
  dismissible = true,
  children,
}: GlassModalProps) {
  const ref = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (visible) {
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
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

  if (!visible) return null;

  return (
    <dialog
      ref={ref}
      onClick={(e) => {
        if (dismissible && e.target === ref.current) {
          onClose();
        }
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

  return (
    <GlassModal visible={visible} onClose={onCancel} dismissible={!loading} position="center">
      <h2 className="mb-2 text-center text-[18px] font-bold text-[var(--text-primary)]">{title}</h2>
      <p className="mb-5 text-center text-[14px] leading-[21px] text-[var(--text-secondary)]">
        {message}
      </p>
      <div className="flex gap-2.5">
        <button
          type="button"
          onClick={onCancel}
          disabled={loading}
          className="yuki-pressable flex h-[46px] flex-1 items-center justify-center text-[15px] font-semibold text-[var(--text-primary)] disabled:opacity-50"
          style={{
            borderRadius: MODAL_INNER_RADIUS,
            backgroundColor: 'var(--fill-subtle)',
          }}
        >
          {cancelText ?? t('common.cancel')}
        </button>
        <button
          type="button"
          onClick={onConfirm}
          disabled={loading}
          className="yuki-pressable flex h-[46px] flex-1 items-center justify-center text-[15px] font-semibold text-white disabled:opacity-50"
          style={{
            borderRadius: MODAL_INNER_RADIUS,
            backgroundColor: danger ? 'var(--danger)' : 'var(--accent)',
          }}
        >
          {loading ? t('error.processing') : (confirmText ?? t('common.confirm'))}
        </button>
      </div>
    </GlassModal>
  );
}
