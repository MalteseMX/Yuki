import {
  ApiError,
  computeCompressedTargetSize,
  formatMessagePreview,
  type DraftAttachment,
  type Message,
  type MessagePart,
} from '@yuki/core';
import {
  ArrowUp,
  CalendarClock,
  Check,
  FileText,
  ImagePlus,
  Loader2,
  Paperclip,
  Square,
  X,
} from 'lucide-react';
import {
  useEffect,
  useRef,
  useState,
  type ClipboardEvent,
  type DragEvent,
  type KeyboardEvent,
} from 'react';
import { yukiApi } from '@/adapters/api.ts';
import { Button } from '@/components/ui/button.tsx';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip.tsx';
import { cn } from '@/lib/cn.ts';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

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
 * Minimalist desktop & tablet chat composer:
 * integrated surface with inline reply bar, drag-and-drop & clipboard upload,
 * flat toolbar controls (no mobile 9-grid drawer), IME-safe Enter submit.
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
  const [originalQuality, setOriginalQuality] = useState(false);
  const [activeUploads, setActiveUploads] = useState(0);
  const [uploadProgress, setUploadProgress] = useState(0);
  const [sending, setSending] = useState(false);
  const [dragging, setDragging] = useState(false);

  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const imageInputRef = useRef<HTMLInputElement>(null);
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
    el.style.height = `${Math.min(180, Math.max(40, el.scrollHeight))}px`;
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

  const handleDragOver = (e: DragEvent<HTMLDivElement>) => {
    if (e.dataTransfer.types.includes('Files')) {
      e.preventDefault();
      if (!dragging) setDragging(true);
    }
  };

  const handleDragLeave = (e: DragEvent<HTMLDivElement>) => {
    if (!e.currentTarget.contains(e.relatedTarget as Node | null)) {
      setDragging(false);
    }
  };

  const handleDrop = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    setDragging(false);
    if (e.dataTransfer.files?.length) {
      void handleFilesSelected(e.dataTransfer.files);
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
    if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing && e.keyCode !== 229) {
      e.preventDefault();
      void handleSubmit();
    }
  };

  return (
    <div
      onDragOver={handleDragOver}
      onDragLeave={handleDragLeave}
      onDrop={handleDrop}
      className="px-4 pt-2 pb-[max(14px,env(safe-area-inset-bottom,14px))]"
    >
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
        ref={fileInputRef}
        type="file"
        multiple
        className="hidden"
        onChange={(e) => {
          if (e.target.files?.length) void handleFilesSelected(e.target.files, 'file');
          e.target.value = '';
        }}
      />

      <div
        className={cn(
          'rounded-[16px] bg-(--bg-2) transition-shadow focus-within:ring-2 focus-within:ring-ring/35',
          dragging && 'ring-2 ring-(--accent)',
        )}
      >
        {/* Reply Bar */}
        {replyTarget ? (
          <div className="flex items-center gap-2.5 border-b border-(--separator)/60 px-3.5 py-2">
            <span className="h-6 w-[2.5px] shrink-0 rounded-full bg-(--accent)" />
            <div className="min-w-0 flex-1">
              <p className="truncate text-[11.5px] font-semibold text-(--accent-text)">
                {t('chat.replyTo', {
                  name:
                    replyTarget.role === 'user'
                      ? t('chat.me')
                      : replySenderName || t('chat.assistant'),
                })}
              </p>
              <p className="truncate text-[12px] text-muted-foreground">
                {formatMessagePreview(replyTarget, t)}
              </p>
            </div>
            <Button
              type="button"
              variant="ghost"
              size="icon-xs"
              onClick={onCancelReply}
              aria-label={t('common.cancel')}
            >
              <X className="size-3.5" strokeWidth={1.75} />
            </Button>
          </div>
        ) : null}

        {/* Upload Progress */}
        {uploading ? (
          <div className="flex items-center gap-2.5 border-b border-(--separator)/60 px-3.5 py-2">
            <Loader2 className="size-3.5 shrink-0 animate-spin text-(--accent)" aria-hidden="true" />
            <div className="min-w-0 flex-1">
              <p className="mb-1 text-[11.5px] font-medium text-foreground">
                {t('chat.uploading', { percent: Math.round(uploadProgress * 100) })}
              </p>
              <div className="h-1 overflow-hidden rounded-full bg-(--fill)">
                <div
                  className="h-full rounded-full bg-(--accent) transition-all duration-150"
                  style={{ width: `${Math.max(6, Math.round(uploadProgress * 100))}%` }}
                />
              </div>
            </div>
            <Button
              type="button"
              variant="ghost"
              size="icon-xs"
              onClick={cancelUploads}
              aria-label={t('common.cancel')}
            >
              <X className="size-3.5" strokeWidth={1.75} />
            </Button>
          </div>
        ) : null}

        {/* Pending Attachments */}
        {attachments.length > 0 ? (
          <div className="flex flex-wrap gap-1.5 px-3 pt-2.5">
            {attachments.map((att) => (
              <div
                key={att.assetId}
                className="flex items-center gap-1.5 rounded-[10px] bg-(--bg-cell) py-1 pr-1.5 pl-1.5 text-[12px] shadow-(--shadow-control)"
              >
                {att.localUri ? (
                  <img
                    src={att.localUri}
                    alt={att.filename}
                    className="size-5 rounded-[6px] object-cover"
                  />
                ) : (
                  <FileText className="size-4 text-(--accent-text)" strokeWidth={1.75} />
                )}
                <span className="max-w-[140px] truncate text-foreground">{att.filename}</span>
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
                  className="flex size-4 items-center justify-center rounded-full border-0 bg-transparent text-muted-foreground hover:bg-(--fill-2) hover:text-foreground"
                >
                  <X className="size-3" strokeWidth={2} />
                </button>
              </div>
            ))}
          </div>
        ) : null}

        {/* Textarea */}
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
          onKeyDown={handleKeyDown}
          onPaste={handlePaste}
          placeholder={t('chat.placeholder')}
          className="block max-h-[180px] min-h-[40px] w-full resize-none border-0 bg-transparent px-3.5 pt-3 pb-1 text-[14px] leading-relaxed text-foreground placeholder:text-(--placeholder) focus:outline-none"
        />

        {/* Bottom Compact Toolbar */}
        <div className="flex items-center justify-between gap-2 px-2 pb-2">
          <div className="flex items-center gap-0.5">
            <Tooltip>
              <TooltipTrigger
                render={
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-sm"
                    onClick={() => imageInputRef.current?.click()}
                    aria-label={t('chat.photoLibrary')}
                    className="text-muted-foreground hover:text-foreground"
                  />
                }
              >
                <ImagePlus className="size-4" strokeWidth={1.75} />
              </TooltipTrigger>
              <TooltipContent>{t('chat.photoLibrary')}</TooltipContent>
            </Tooltip>

            <Tooltip>
              <TooltipTrigger
                render={
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-sm"
                    onClick={() => fileInputRef.current?.click()}
                    aria-label={t('chat.file')}
                    className="text-muted-foreground hover:text-foreground"
                  />
                }
              >
                <Paperclip className="size-4" strokeWidth={1.75} />
              </TooltipTrigger>
              <TooltipContent>{t('chat.file')}</TooltipContent>
            </Tooltip>

            <Tooltip>
              <TooltipTrigger
                render={
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-sm"
                    onClick={onOpenSchedules}
                    aria-label={t('chat.remind')}
                    className="text-muted-foreground hover:text-foreground"
                  />
                }
              >
                <CalendarClock className="size-4" strokeWidth={1.75} />
              </TooltipTrigger>
              <TooltipContent>{t('chat.remind')}</TooltipContent>
            </Tooltip>

            <button
              type="button"
              aria-pressed={originalQuality}
              onClick={() => setOriginalQuality((v) => !v)}
              className={cn(
                'ml-1 inline-flex h-7 items-center gap-1 rounded-full border-0 px-2.5 text-[11.5px] font-medium transition-colors',
                originalQuality
                  ? 'bg-(--status-info-bg) text-(--status-info-fg)'
                  : 'bg-transparent text-muted-foreground hover:bg-(--fill-2) hover:text-foreground',
              )}
            >
              {originalQuality ? <Check className="size-3" strokeWidth={2.2} /> : null}
              <span>{originalQuality ? t('chat.originalImage') : t('chat.standardQuality')}</span>
            </button>
          </div>

          {isRunning && !canSend && onCancelRun ? (
            <Button
              type="button"
              variant="destructive"
              size="icon-sm"
              onClick={onCancelRun}
              aria-label={t('chat.stop')}
              className="rounded-full"
            >
              <Square className="size-3.5 fill-current" strokeWidth={1.75} />
            </Button>
          ) : (
            <Button
              type="button"
              size="icon-sm"
              disabled={!canSend}
              onClick={() => void handleSubmit()}
              aria-label={t('chat.send')}
              className="rounded-full"
            >
              <ArrowUp className="size-4" strokeWidth={2.2} />
            </Button>
          )}
        </div>
      </div>
    </div>
  );
}
