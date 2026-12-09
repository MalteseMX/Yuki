export type MediaCacheVariant = 'thumb' | 'full' | 'file';

export function sanitizeMediaFilename(rawName?: string): string {
  const trimmed = rawName?.trim() || 'attachment';
  const cleaned = trimmed.replace(/[^a-zA-Z0-9._\u4e00-\u9fff-]+/g, '_').replace(/^[._]+/, '');
  return (cleaned || 'attachment').slice(0, 80);
}

/**
 * Builds a deterministic, collision-safe disk cache filename for an asset & variant.
 */
export function buildMediaCacheFilename(
  assetId: string,
  variant: MediaCacheVariant,
  filename?: string,
): string {
  const safeId = assetId.replace(/[^a-zA-Z0-9_-]/g, '');
  if (variant === 'file') {
    return `${safeId.slice(0, 16)}_${sanitizeMediaFilename(filename)}`;
  }
  const extMatch = filename?.match(/(\.[a-zA-Z0-9]{2,5})$/);
  const ext = extMatch ? extMatch[1].toLowerCase() : '.jpg';
  return `${safeId}_${variant}${ext}`;
}

/**
 * Formats a byte count into a human-readable storage label (e.g. 0 B, 14.2 KB, 8.6 MB).
 */
export function formatByteSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB'];
  let val = bytes;
  let idx = 0;
  while (val >= 1024 && idx < units.length - 1) {
    val /= 1024;
    idx += 1;
  }
  if (idx === 0) return `${Math.round(val)} B`;
  return `${val >= 100 ? val.toFixed(0) : val.toFixed(1)} ${units[idx]}`;
}
