import {
  ApiError,
  computeCompressedTargetSize,
  concentric,
  formatMessagePreview,
  Radii,
  type DraftAttachment,
  type Message,
  type MessagePart,
} from '@yuki/core';
import { Loader2 } from 'lucide-react';
import { useEffect, useRef, useState, type ClipboardEvent, type KeyboardEvent } from 'react';
import { yukiApi } from '@/adapters/api.ts';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface.tsx';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

// Exact 1:1 concentric geometry from frontend/app/src/components/chat/glass-composer.tsx
const COMPOSER_PAD = 6;
const CIRCLE_BTN_SIZE = 36;
const COMPOSER_OUTER_RADIUS = CIRCLE_BTN_SIZE / 2 + COMPOSER_PAD; // 24
const TRAY_OUTER_RADIUS = 24;
const TRAY_PAD = 12;
const TRAY_ICON_RADIUS = concentric(TRAY_OUTER_RADIUS, TRAY_PAD); // 12
const ATTACH_OUTER_RADIUS = 15;
const ATTACH_PAD = 5;
const ATTACH_THUMB_RADIUS = concentric(ATTACH_OUTER_RADIUS, ATTACH_PAD); // 10

interface GlassComposerProps {
  initialText?: string;
  initialAttachments?: DraftAttachment[];
  replyTarget?: Message | null;
  replySenderName?: string;
  isRunning?: boolean;
  onCancelRun?: () => void;
  onCancelReply?: () => void;
  onDraftChange?: (text: string, attachments: DraftAttachment[]) => void;
  onSend: (text: string, parts: MessagePart[], replyToSeq?: number) => Promise<void>;
  onOpenSchedules: () => void;
  onError?: (msg: string) => void;
}

async function compressImageIfNeeded(
  file: File,
  useOriginal: boolean,
): Promise<{ blob: Blob; filename: string; mimeType: string; width?: number; height?: number }> {
  const objectUrl = URL.createObjectURL(file);
  try {
    const img = await new Promise<HTMLImageElement | null>((resolve) => {
      const el = new Image();
      el.onload = () => resolve(el);
      el.onerror = () => resolve(null);
      el.src = objectUrl;
    });
    if (!img || !img.naturalWidth || !img.naturalHeight) {
      return {
        blob: file,
        filename: file.name || `image-${Date.now()}.jpg`,
        mimeType: file.type || 'image/jpeg',
      };
    }

    const natW = img.naturalWidth;
    const natH = img.naturalHeight;
    if (useOriginal || file.type === 'image/gif' || file.type === 'image/svg+xml') {
      return {
        blob: file,
        filename: file.name || `image-${Date.now()}.jpg`,
        mimeType: file.type || 'image/jpeg',
        width: natW,
        height: natH,
      };
    }

    const target = computeCompressedTargetSize(natW, natH, 1600);
    const outW = target?.width ?? natW;
    const outH = target?.height ?? natH;
    const canvas = document.createElement('canvas');
    canvas.width = outW;
    canvas.height = outH;
    const ctx = canvas.getContext('2d');
    if (!ctx) {
      return {
        blob: file,
        filename: file.name || `image-${Date.now()}.jpg`,
        mimeType: file.type || 'image/jpeg',
        width: natW,
        height: natH,
      };
    }
    ctx.drawImage(img, 0, 0, outW, outH);
    const compressed = await new Promise<Blob | null>((resolve) =>
      canvas.toBlob(resolve, 'image/jpeg', 0.82),
    );
    if (!compressed || compressed.size >= file.size) {
      return {
        blob: file,
        filename: file.name || `image-${Date.now()}.jpg`,
        mimeType: file.type || 'image/jpeg',
        width: natW,
        height: natH,
      };
    }
    const baseName = (file.name || `image-${Date.now()}`).replace(/\.[^.]+$/, '');
    return {
      blob: compressed,
      filename: `${baseName}.jpg`,
      mimeType: 'image/jpeg',
      width: outW,
      height: outH,
    };
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}

/**
 * 1:1 Web mirror of App's floating GlassComposer:
 * Floating Liquid Glass capsule, + tray (Photo / Camera / File / Remind + Original Quality toggle),
 * reply banner, upload progress chip, attachment chips, IME-safe Enter submit, Send/Stop button.
 */
export function GlassComposer({
  initialText = '',
  initialAttachments = [],
  replyTarget,
  replySenderName,
  isRunning = false,
  onCancelRun,
  onCancelReply,
  onDraftChange,
  onSend,
  onOpenSchedules,
  onError,
}: GlassComposerProps) {
  const { t } = useAppTranslation();
  const [text, setText] = useState(initialText);
  const [attachments, setAttachments] = useState<DraftAttachment[]>(initialAttachments);
  const [menuOpen, setMenuOpen] = useState(false);
  const [originalQuality, setOriginalQuality] = useState(false);
  const [activeUploads, setActiveUploads] = useState(0);
  const [uploadProgress, setUploadProgress] = useState(0);
  const [sending, setSending] = useState(false);

  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const imageInputRef = useRef<HTMLInputElement>(null);
  const cameraInputRef = useRef<HTMLInputElement>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const uploadControllersRef = useRef<Set<AbortController>>(new Set());
  const latestTextRef = useRef(text);
  const latestAttachmentsRef = useRef(attachments);

  const uploading = activeUploads > 0;
  const canSend = (text.trim().length > 0 || attachments.length > 0) && !uploading && !sending;

  useEffect(() => {
    latestTextRef.current = text;
  }, [text]);

  useEffect(() => {
    latestAttachmentsRef.current = attachments;
  }, [attachments]);

  useEffect(() => {
    if (replyTarget) {
      textareaRef.current?.focus();
    }
  }, [replyTarget]);

  useEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = `${Math.min(120, Math.max(CIRCLE_BTN_SIZE, el.scrollHeight))}px`;
  }, [text]);

  useEffect(() => {
    const controllers = uploadControllersRef.current;
    return () => {
      for (const ctrl of controllers) ctrl.abort();
      controllers.clear();
    };
  }, []);

  const cancelUploads = () => {
    for (const ctrl of uploadControllersRef.current) ctrl.abort();
    uploadControllersRef.current.clear();
  };

  const uploadSingleFile = async (file: File, kind: 'image' | 'file') => {
    const useOriginal = originalQuality;
    const controller = new AbortController();
    uploadControllersRef.current.add(controller);
    setActiveUploads((c) => c + 1);
    setUploadProgress(0.05);
    let previewUrl: string | undefined;
    let uploadBlob: Blob = file;
    let uploadName = file.name || `${kind}-${Date.now()}`;
    let uploadMime = file.type || 'application/octet-stream';
    let dims: { width?: number; height?: number } = {};

    if (kind === 'image') {
      const prepared = await compressImageIfNeeded(file, useOriginal);
      uploadBlob = prepared.blob;
      uploadName = prepared.filename;
      uploadMime = prepared.mimeType;
      dims = { width: prepared.width, height: prepared.height };
      previewUrl = URL.createObjectURL(uploadBlob);
    }

    try {
      const asset = await yukiApi.uploadMedia(
        {
          blob: uploadBlob,
          name: uploadName,
          mimeType: uploadMime,
        },
        {
          signal: controller.signal,
          onProgress: (frac) => setUploadProgress(frac),
        },
      );
      const added: DraftAttachment = {
        assetId: asset.id,
        type: kind,
        filename: asset.filename || uploadName,
        mimeType: asset.mimeType || uploadMime,
        localUri: previewUrl,
        width: dims.width,
        height: dims.height,
      };
      const nextAtts = [...latestAttachmentsRef.current, added];
      latestAttachmentsRef.current = nextAtts;
      setAttachments(nextAtts);
      onDraftChange?.(latestTextRef.current, nextAtts);
    } catch (err) {
      if (previewUrl) URL.revokeObjectURL(previewUrl);
      if (err instanceof ApiError && err.code === 'upload_cancelled') {
        onError?.(t('chat.uploadCancelled'));
      } else {
        onError?.(err instanceof ApiError ? err.message : t('chat.attachmentFailed'));
      }
    } finally {
      uploadControllersRef.current.delete(controller);
      setActiveUploads((c) => {
        const next = Math.max(0, c - 1);
        if (next === 0) setUploadProgress(0);
        return next;
      });
    }
  };

  const handleFilesSelected = async (files: FileList | File[], forceKind?: 'image' | 'file') => {
    setMenuOpen(false);
    for (const f of Array.from(files)) {
      const kind = forceKind ?? (f.type.startsWith('image/') ? 'image' : 'file');
      await uploadSingleFile(f, kind);
    }
  };

  const handlePaste = (e: ClipboardEvent<HTMLTextAreaElement>) => {
    const pastedFiles = Array.from(e.clipboardData.files ?? []);
    if (pastedFiles.length > 0) {
      e.preventDefault();
      void handleFilesSelected(pastedFiles);
    }
  };

  const handleSubmit = async () => {
    if (!canSend) return;
    const content = text.trim();
    const parts: MessagePart[] = [];
    if (content) parts.push({ type: 'text', text: content });
    for (const att of attachments) {
      parts.push({
        type: att.type,
        assetId: att.assetId,
        filename: att.filename,
        mimeType: att.mimeType,
        ...(att.width && att.height ? { width: att.width, height: att.height } : {}),
      });
    }
    const replySeq = replyTarget && replyTarget.seq > 0 ? Math.floor(replyTarget.seq) : undefined;
    latestTextRef.current = '';
    latestAttachmentsRef.current = [];
    setText('');
    setAttachments([]);
    setMenuOpen(false);
    onDraftChange?.('', []);
    onCancelReply?.();
    setSending(true);
    try {
      await onSend(content, parts, replySeq);
    } finally {
      setSending(false);
    }
  };

  const handleKeyDown = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    // IME-safe Enter submit (guards CJK composition and legacy keyCode 229)
    if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing && e.keyCode !== 229) {
      e.preventDefault();
      void handleSubmit();
    }
  };

  return (
    <div className="flex flex-col gap-2 pr-[max(14px,env(safe-area-inset-right,14px))] pb-[max(16px,env(safe-area-inset-bottom,16px))] pl-[max(14px,env(safe-area-inset-left,14px))]">
      {/* Hidden file pickers */}
      <input
        ref={imageInputRef}
        type="file"
        accept="image/*"
        multiple
        className="hidden"
        onChange={(e) => {
          if (e.target.files?.length) void handleFilesSelected(e.target.files, 'image');
          e.target.value = '';
        }}
      />
      <input
        ref={cameraInputRef}
        type="file"
        accept="image/*"
        capture="environment"
        className="hidden"
        onChange={(e) => {
          if (e.target.files?.length) void handleFilesSelected(e.target.files, 'image');
          e.target.value = '';
        }}
      />
      <input
        ref={fileInputRef}
        type="file"
        multiple
        className="hidden"
        onChange={(e) => {
          if (e.target.files?.length) void handleFilesSelected(e.target.files, 'file');
          e.target.value = '';
        }}
      />

      {/* Floating '+' Quick Action Tray */}
      {menuOpen ? (
        <LiquidGlassSurface
          variant="island"
          radius={TRAY_OUTER_RADIUS}
          floating
          className="flex flex-col gap-2.5"
          style={{ padding: TRAY_PAD }}
        >
          <div className="flex justify-around">
            <button
              type="button"
              onClick={() => imageInputRef.current?.click()}
              className="yuki-pressable flex min-w-[68px] flex-col items-center gap-1.5 border-0 bg-transparent px-1"
            >
              <div
                className="flex size-[44px] items-center justify-center"
                style={{
                  borderRadius: TRAY_ICON_RADIUS,
                  backgroundColor: 'var(--accent-soft)',
                }}
              >
                <AppIcon name="image" size={20} color="var(--accent)" />
              </div>
              <span className="text-[11.5px] font-semibold text-[var(--text-primary)]">
                {t('chat.photoLibrary')}
              </span>
            </button>

            <button
              type="button"
              onClick={() => cameraInputRef.current?.click()}
              className="yuki-pressable flex min-w-[68px] flex-col items-center gap-1.5 border-0 bg-transparent px-1"
            >
              <div
                className="flex size-[44px] items-center justify-center"
                style={{
                  borderRadius: TRAY_ICON_RADIUS,
                  backgroundColor: 'var(--success-soft)',
                }}
              >
                <AppIcon name="camera" size={20} color="var(--success)" />
              </div>
              <span className="text-[11.5px] font-semibold text-[var(--text-primary)]">
                {t('chat.takePhoto')}
              </span>
            </button>

            <button
              type="button"
              onClick={() => fileInputRef.current?.click()}
              className="yuki-pressable flex min-w-[68px] flex-col items-center gap-1.5 border-0 bg-transparent px-1"
            >
              <div
                className="flex size-[44px] items-center justify-center"
                style={{
                  borderRadius: TRAY_ICON_RADIUS,
                  backgroundColor: 'var(--purple-soft)',
                }}
              >
                <AppIcon name="document" size={20} color="var(--purple)" />
              </div>
              <span className="text-[11.5px] font-semibold text-[var(--text-primary)]">
                {t('chat.file')}
              </span>
            </button>

            <button
              type="button"
              onClick={() => {
                setMenuOpen(false);
                onOpenSchedules();
              }}
              className="yuki-pressable flex min-w-[68px] flex-col items-center gap-1.5 border-0 bg-transparent px-1"
            >
              <div
                className="flex size-[44px] items-center justify-center"
                style={{
                  borderRadius: TRAY_ICON_RADIUS,
                  backgroundColor: 'var(--warning-soft)',
                }}
              >
                <AppIcon name="clock" size={20} color="var(--warning)" />
              </div>
              <span className="text-[11.5px] font-semibold text-[var(--text-primary)]">
                {t('chat.remind')}
              </span>
            </button>
          </div>

          <div className="flex justify-center">
            <button
              type="button"
              aria-pressed={originalQuality}
              onClick={() => setOriginalQuality((v) => !v)}
              className="yuki-pressable yuki-touch-target flex min-h-[32px] items-center gap-1.5 rounded-full border-0 px-3"
              style={{
                backgroundColor: originalQuality ? 'var(--accent-soft)' : 'var(--fill-subtle)',
              }}
            >
              <span
                className="flex size-[15px] items-center justify-center rounded-full border-[1.5px]"
                style={{
                  borderColor: originalQuality ? 'var(--accent-fill)' : 'var(--text-tertiary)',
                  backgroundColor: originalQuality ? 'var(--accent-fill)' : 'transparent',
                }}
              >
                {originalQuality ? <AppIcon name="check" size={10} color="#FFFFFF" /> : null}
              </span>
              <span
                className="text-[12px] font-semibold"
                style={{
                  color: originalQuality ? 'var(--accent)' : 'var(--text-secondary)',
                }}
              >
                {originalQuality ? t('chat.originalImage') : t('chat.standardQuality')}
              </span>
            </button>
          </div>
        </LiquidGlassSurface>
      ) : null}

      {/* Floating Reply Banner */}
      {replyTarget ? (
        <LiquidGlassSurface
          variant="island"
          radius={Radii.island}
          floating
          className="flex items-center gap-2.5 px-3 py-2"
        >
          <span className="h-[30px] w-[3px] shrink-0 rounded-full bg-[var(--accent)]" />
          <div className="min-w-0 flex-1">
            <p className="truncate text-[12px] font-bold text-[var(--accent)]">
              {t('chat.replyTo', {
                name:
                  replyTarget.role === 'user'
                    ? t('chat.me')
                    : replySenderName || t('chat.assistant'),
              })}
            </p>
            <p className="truncate text-[13px] text-[var(--text-secondary)]">
              {formatMessagePreview(replyTarget, t)}
            </p>
          </div>
          <button
            type="button"
            onClick={onCancelReply}
            aria-label={t('common.cancel')}
            className="yuki-pressable yuki-touch-target flex size-8 items-center justify-center rounded-full border-0 bg-transparent"
          >
            <AppIcon name="close" size={16} color="var(--text-secondary)" />
          </button>
        </LiquidGlassSurface>
      ) : null}

      {/* Upload Progress Banner */}
      {uploading ? (
        <LiquidGlassSurface
          variant="chip"
          radius={Radii.island}
          floating
          className="flex items-center gap-2.5 px-3 py-2"
        >
          <Loader2 className="size-4 shrink-0 animate-spin text-[var(--accent)]" aria-hidden="true" />
          <div className="min-w-0 flex-1">
            <p className="mb-1 text-[12.5px] font-semibold text-[var(--text-primary)]">
              {t('chat.uploading', { percent: Math.round(uploadProgress * 100) })}
            </p>
            <div className="h-1 overflow-hidden rounded-full bg-[var(--fill-subtle)]">
              <div
                className="h-full rounded-full bg-[var(--accent)] transition-all duration-150"
                style={{ width: `${Math.max(6, Math.round(uploadProgress * 100))}%` }}
              />
            </div>
          </div>
          <button
            type="button"
            onClick={cancelUploads}
            aria-label={t('common.cancel')}
            className="yuki-pressable yuki-touch-target flex size-8 items-center justify-center rounded-full border-0 bg-transparent"
          >
            <AppIcon name="close" size={16} color="var(--text-secondary)" />
          </button>
        </LiquidGlassSurface>
      ) : null}

      {/* Pending Attachment Chips */}
      {attachments.length > 0 ? (
        <div className="flex gap-2 overflow-x-auto px-0.5">
          {attachments.map((att) => (
            <LiquidGlassSurface
              key={att.assetId}
              variant="chip"
              radius={ATTACH_OUTER_RADIUS}
              floating
              className="flex shrink-0 items-center gap-1.5"
              style={{ padding: ATTACH_PAD, paddingRight: 10 }}
            >
              {att.localUri ? (
                <img
                  src={att.localUri}
                  alt={att.filename}
                  className="size-6 object-cover"
                  style={{ borderRadius: ATTACH_THUMB_RADIUS }}
                />
              ) : (
                <AppIcon name="document" size={16} color="var(--accent)" />
              )}
              <span className="max-w-[120px] truncate text-[12px] text-[var(--text-primary)]">
                {att.filename}
              </span>
              <button
                type="button"
                onClick={() => {
                  const next = latestAttachmentsRef.current.filter(
                    (item) => item.assetId !== att.assetId,
                  );
                  latestAttachmentsRef.current = next;
                  setAttachments(next);
                  onDraftChange?.(latestTextRef.current, next);
                }}
                aria-label={t('common.delete')}
                className="yuki-pressable yuki-touch-target flex size-6 items-center justify-center rounded-full border-0 bg-transparent"
              >
                <AppIcon name="close" size={14} color="var(--text-secondary)" />
              </button>
            </LiquidGlassSurface>
          ))}
        </div>
      ) : null}

      {/* Main Floating Liquid Glass Composer Island */}
      <LiquidGlassSurface
        variant="island"
        radius={COMPOSER_OUTER_RADIUS}
        floating
        className="yuki-focus-ring flex items-end gap-2"
        style={{ padding: COMPOSER_PAD }}
      >
        <button
          type="button"
          onClick={() => setMenuOpen((prev) => !prev)}
          aria-label={t('chat.attach')}
          aria-expanded={menuOpen}
          className="yuki-pressable yuki-touch-target flex shrink-0 items-center justify-center rounded-full border-0"
          style={{
            width: CIRCLE_BTN_SIZE,
            height: CIRCLE_BTN_SIZE,
            backgroundColor: menuOpen ? 'var(--accent-soft)' : 'var(--fill-subtle)',
          }}
        >
          {uploading ? (
            <Loader2 className="size-4 animate-spin text-[var(--accent)]" aria-hidden="true" />
          ) : (
            <AppIcon
              name={menuOpen ? 'close' : 'plus'}
              size={20}
              color={menuOpen ? 'var(--accent)' : 'var(--text-secondary)'}
            />
          )}
        </button>

        <textarea
          ref={textareaRef}
          rows={1}
          value={text}
          aria-label={t('chat.placeholder')}
          onChange={(e) => {
            const nextText = e.target.value;
            latestTextRef.current = nextText;
            setText(nextText);
            onDraftChange?.(nextText, latestAttachmentsRef.current);
          }}
          onFocus={() => setMenuOpen(false)}
          onKeyDown={handleKeyDown}
          onPaste={handlePaste}
          placeholder={t('chat.placeholder')}
          className="max-h-[120px] min-h-[36px] min-w-0 flex-1 resize-none border-0 bg-transparent py-[7px] text-[15.5px] leading-[21px] text-[var(--text-primary)] placeholder:text-[var(--text-tertiary)] focus:outline-none"
        />

        {isRunning && !canSend && onCancelRun ? (
          <button
            type="button"
            onClick={onCancelRun}
            aria-label={t('chat.stop')}
            className="yuki-pressable yuki-touch-target flex shrink-0 items-center justify-center rounded-full border-0"
            style={{
              width: CIRCLE_BTN_SIZE,
              height: CIRCLE_BTN_SIZE,
              backgroundColor: 'var(--danger-fill)',
            }}
          >
            <AppIcon name="stop" size={16} color="#FFFFFF" />
          </button>
        ) : (
          <button
            type="button"
            disabled={!canSend}
            onClick={() => void handleSubmit()}
            aria-label={t('chat.send')}
            className="yuki-pressable yuki-touch-target flex shrink-0 items-center justify-center rounded-full border-0 disabled:cursor-not-allowed"
            style={{
              width: CIRCLE_BTN_SIZE,
              height: CIRCLE_BTN_SIZE,
              backgroundColor: canSend ? 'var(--accent-fill)' : 'var(--fill-subtle)',
            }}
          >
            <AppIcon name="send" size={18} color={canSend ? '#FFFFFF' : 'var(--text-tertiary)'} />
          </button>
        )}
      </LiquidGlassSurface>
    </div>
  );
}
