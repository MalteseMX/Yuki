import { useEffect, useRef, useState } from 'react';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

export function ZoomableLightbox({ uri, onClose }: { uri: string | null; onClose: () => void }) {
  const { t } = useAppTranslation();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const [zoomState, setZoomState] = useState<{ uri: string | null; scale: number }>({
    uri: null,
    scale: 1,
  });
  const zoom = zoomState.uri === uri ? zoomState.scale : 1;

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (uri) {
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [uri]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    const onCancel = (e: Event) => {
      e.preventDefault();
      onClose();
    };
    dialog.addEventListener('cancel', onCancel);
    return () => dialog.removeEventListener('cancel', onCancel);
  }, [onClose]);

  const toggleZoom = () => {
    setZoomState({ uri, scale: zoom > 1 ? 1 : 2 });
  };

  return (
    <dialog
      ref={dialogRef}
      aria-label={t('chat.imagePreview')}
      onClick={(e) => {
        if (e.target === dialogRef.current) onClose();
      }}
      className="yuki-lightbox-dialog"
    >
      {uri ? (
        <div
          className="relative flex h-full w-full items-center justify-center"
          onClick={onClose}
        >
          <div
            className="absolute inset-x-4 top-3 z-10 flex items-center justify-between"
            onClick={(e) => e.stopPropagation()}
          >
            <button
              type="button"
              onClick={onClose}
              aria-label={t('common.close')}
              className="flex size-10 items-center justify-center rounded-full border-0 bg-white/16 text-white transition-colors hover:bg-white/24"
            >
              <AppIcon name="close" size={20} color="#FFFFFF" />
            </button>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={toggleZoom}
                aria-label={zoom > 1 ? t('browser.resetZoom') : t('browser.expandToolbar')}
                className="flex size-10 items-center justify-center rounded-full border-0 bg-white/16 text-white transition-colors hover:bg-white/24"
              >
                <AppIcon name={zoom > 1 ? 'contract' : 'expand'} size={18} color="#FFFFFF" />
              </button>
              <a
                href={uri}
                target="_blank"
                rel="noopener noreferrer"
                aria-label={t('chat.saveImage')}
                className="flex size-10 items-center justify-center rounded-full bg-white/16 text-white transition-colors hover:bg-white/24"
              >
                <AppIcon name="share" size={19} color="#FFFFFF" />
              </a>
            </div>
          </div>

          <img
            src={uri}
            alt=""
            onClick={(e) => {
              e.stopPropagation();
              toggleZoom();
            }}
            className="max-h-[84dvh] max-w-[92dvw] cursor-zoom-in object-contain transition-transform duration-200"
            style={{ transform: `scale(${zoom})` }}
          />
        </div>
      ) : null}
    </dialog>
  );
}
