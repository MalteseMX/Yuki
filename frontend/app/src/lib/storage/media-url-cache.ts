import { yukiApi } from '@/lib/api/yuki';
import { getCachedMediaUri } from '@/lib/storage/media-cache';

const MEDIA_URL_TTL_MS = 10 * 60 * 1000;
const MIN_MEDIA_URL_TTL_MS = 30 * 1000;

export interface CachedMediaUrl {
  url: string;
  thumb?: string;
  expiresAtMs: number;
}

const mediaUrlCache = new Map<string, CachedMediaUrl>();
const mediaUrlInflight = new Map<string, Promise<CachedMediaUrl>>();

export function clearMediaUrlCache(): void {
  mediaUrlCache.clear();
  mediaUrlInflight.clear();
}

export function getCachedMediaUrl(assetId: string): CachedMediaUrl | null {
  const cached = mediaUrlCache.get(assetId);
  if (!cached) return null;
  if (cached.expiresAtMs <= Date.now()) {
    mediaUrlCache.delete(assetId);
    return null;
  }
  return cached;
}

export function invalidateMediaUrl(assetId: string): void {
  mediaUrlCache.delete(assetId);
}

export async function fetchSignedMediaUrl(
  assetId: string,
  forceRefresh = false,
): Promise<CachedMediaUrl> {
  if (!forceRefresh) {
    const cached = getCachedMediaUrl(assetId);
    if (cached) return cached;
  } else {
    mediaUrlCache.delete(assetId);
  }

  const inflight = mediaUrlInflight.get(assetId);
  if (inflight && !forceRefresh) {
    return inflight;
  }

  const task = yukiApi
    .getMediaUrl(assetId)
    .then((res) => {
      const now = Date.now();
      const parsedExp = res.expiresAt ? Date.parse(res.expiresAt) : Number.NaN;
      const serverSafeExp = Number.isFinite(parsedExp) ? parsedExp - 60_000 : now + MEDIA_URL_TTL_MS;
      const expiresAtMs = Math.max(
        now + MIN_MEDIA_URL_TTL_MS,
        Math.min(now + MEDIA_URL_TTL_MS, serverSafeExp),
      );
      const entry: CachedMediaUrl = {
        url: res.url,
        thumb: res.thumbnailUrl || res.url,
        expiresAtMs,
      };
      mediaUrlCache.set(assetId, entry);
      return entry;
    })
    .finally(() => {
      mediaUrlInflight.delete(assetId);
    });

  mediaUrlInflight.set(assetId, task);
  return task;
}

export function getDiskBackedMediaUrl(assetId: string): CachedMediaUrl | null {
  const fullLocal = getCachedMediaUri(assetId, 'full');
  const thumbLocal = getCachedMediaUri(assetId, 'thumb');
  if (fullLocal || thumbLocal) {
    return {
      url: fullLocal ?? thumbLocal!,
      thumb: thumbLocal ?? fullLocal!,
      expiresAtMs: Number.MAX_SAFE_INTEGER,
    };
  }
  return getCachedMediaUrl(assetId);
}
