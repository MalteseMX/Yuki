import { Directory, File as ExpoFile, Paths } from 'expo-file-system';
import { Image } from 'expo-image';
import { Platform } from 'react-native';
import {
  buildMediaCacheFilename,
  type MediaCacheVariant,
} from '@/lib/storage/media-cache-utils';

const MEDIA_DIR_NAME = 'yuki-media';
const ATTACHMENTS_DIR_NAME = 'yuki-attachments';
const LIGHTBOX_DIR_NAME = 'yuki-lightbox';

const inflightDownloads = new Map<string, Promise<ExpoFile | null>>();

export interface MediaCacheStats {
  totalBytes: number;
  fileCount: number;
}

function getCacheDirectory(variant: MediaCacheVariant): Directory {
  const dirName = variant === 'file' ? ATTACHMENTS_DIR_NAME : MEDIA_DIR_NAME;
  const dir = new Directory(Paths.cache, dirName);
  if (!dir.exists) {
    dir.create({ intermediates: true, idempotent: true });
  }
  return dir;
}

/**
 * Returns the cached local ExpoFile if present and non-empty on disk, or null.
 * Allows instant offline rendering even after presigned object-storage URLs expire.
 */
export function getCachedMediaFile(
  assetId: string,
  variant: MediaCacheVariant,
  filename?: string,
): ExpoFile | null {
  if (Platform.OS === 'web' || !assetId) return null;
  try {
    const dir = getCacheDirectory(variant);
    const file = new ExpoFile(dir, buildMediaCacheFilename(assetId, variant, filename));
    if (file.exists && (file.size ?? 0) > 0) {
      return file;
    }
    return null;
  } catch {
    return null;
  }
}

export function getCachedMediaUri(
  assetId: string,
  variant: MediaCacheVariant,
  filename?: string,
): string | null {
  return getCachedMediaFile(assetId, variant, filename)?.uri ?? null;
}

/**
 * Downloads a remote media asset into the private app disk cache (deduplicated per key).
 */
export async function downloadAndCacheMedia(
  assetId: string,
  variant: MediaCacheVariant,
  remoteUrl: string,
  filename?: string,
): Promise<ExpoFile | null> {
  if (Platform.OS === 'web' || !assetId || !remoteUrl) return null;
  const existing = getCachedMediaFile(assetId, variant, filename);
  if (existing) return existing;

  const key = `${variant}:${assetId}:${filename ?? ''}`;
  const pending = inflightDownloads.get(key);
  if (pending) return pending;

  const task = (async (): Promise<ExpoFile | null> => {
    try {
      const dir = getCacheDirectory(variant);
      const target = new ExpoFile(dir, buildMediaCacheFilename(assetId, variant, filename));
      const downloaded = await ExpoFile.downloadFileAsync(remoteUrl, target, { idempotent: true });
      if (downloaded.exists && (downloaded.size ?? 0) > 0) {
        return downloaded;
      }
      return null;
    } catch {
      return null;
    } finally {
      inflightDownloads.delete(key);
    }
  })();

  inflightDownloads.set(key, task);
  return task;
}

/**
 * Copies a locally picked image into the offline media cache right after upload
 * so the sender can view it offline immediately without re-downloading.
 */
export function cacheLocalFileForAsset(
  assetId: string,
  variant: MediaCacheVariant,
  localUri: string,
  filename?: string,
): void {
  if (Platform.OS === 'web' || !assetId || !localUri) return;
  try {
    const src = new ExpoFile(localUri);
    if (!src.exists) return;
    const dir = getCacheDirectory(variant);
    const dest = new ExpoFile(dir, buildMediaCacheFilename(assetId, variant, filename));
    if (dest.exists) return;
    src.copy(dest);
  } catch {
    // ignore best-effort cache copy failures
  }
}

function measureDirectory(dir: Directory): MediaCacheStats {
  let totalBytes = 0;
  let fileCount = 0;
  if (!dir.exists) return { totalBytes: 0, fileCount: 0 };
  try {
    for (const entry of dir.list()) {
      if (entry instanceof Directory) {
        const sub = measureDirectory(entry);
        totalBytes += sub.totalBytes;
        fileCount += sub.fileCount;
      } else if (entry instanceof ExpoFile) {
        totalBytes += entry.size ?? 0;
        fileCount += 1;
      }
    }
  } catch {
    // ignore unreadable entries
  }
  return { totalBytes, fileCount };
}

/**
 * Computes total bytes and file count across Yuki's private media & attachment caches.
 * Does NOT include encrypted SQLCipher chat databases.
 */
export async function getMediaCacheStats(): Promise<MediaCacheStats> {
  if (Platform.OS === 'web') return { totalBytes: 0, fileCount: 0 };
  let totalBytes = 0;
  let fileCount = 0;
  for (const name of [MEDIA_DIR_NAME, ATTACHMENTS_DIR_NAME, LIGHTBOX_DIR_NAME]) {
    const dir = new Directory(Paths.cache, name);
    const stats = measureDirectory(dir);
    totalBytes += stats.totalBytes;
    fileCount += stats.fileCount;
  }
  return { totalBytes, fileCount };
}

/**
 * Clears all cached media images, attachments, lightbox temp files, and expo-image disk cache.
 * Preserves encrypted SQLCipher chat history databases untouched.
 */
export async function clearMediaDiskCache(): Promise<void> {
  if (Platform.OS !== 'web') {
    for (const name of [MEDIA_DIR_NAME, ATTACHMENTS_DIR_NAME, LIGHTBOX_DIR_NAME]) {
      try {
        const dir = new Directory(Paths.cache, name);
        if (dir.exists) {
          dir.delete();
        }
      } catch {
        // ignore delete failures
      }
    }
  }
  try {
    await Image.clearDiskCache();
    await Image.clearMemoryCache();
  } catch {
    // ignore expo-image cache clear errors
  }
}
