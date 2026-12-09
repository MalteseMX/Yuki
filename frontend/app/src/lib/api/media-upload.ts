import { File as ExpoFile, FileMode, type FileHandle } from 'expo-file-system';
import { Platform } from 'react-native';
import { ApiError, apiRequest } from '@/lib/api/client';
import type { MediaAsset } from '@/lib/types/api';
import { translate as t } from '@/lib/i18n';

const MAX_UPLOAD_BYTES = 2 * 1024 * 1024 * 1024;
const UPLOAD_ATTEMPTS = 3;

type UploadFile = {
  uri: string;
  name: string;
  mimeType: string;
  webFile?: File;
};

export interface UploadMediaOptions {
  onProgress?: (fraction: number) => void;
  signal?: AbortSignal;
}

type UploadSession = {
  asset: MediaAsset;
  part_bytes: number;
};

type SignedPart = {
  url: string;
  headers: Record<string, string>;
};

async function readPart(handle: FileHandle, length: number): Promise<ArrayBuffer> {
  const first = await handle.readBytes(length);
  if (first.byteLength === length && first.byteOffset === 0 && first.buffer.byteLength === length) {
    return first.buffer;
  }
  const bytes = new Uint8Array(length);
  bytes.set(first);
  let offset = first.byteLength;
  while (offset < length) {
    const chunk = await handle.readBytes(length - offset);
    if (!chunk.byteLength) {
      throw new ApiError(0, t('error.fileIncomplete'));
    }
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return bytes.buffer;
}

function isAbortError(error: unknown): boolean {
  return error instanceof Error && error.name === 'AbortError';
}

function throwIfAborted(signal?: AbortSignal): void {
  if (signal?.aborted) {
    const err = new Error(t('chat.uploadCancelled'));
    err.name = 'AbortError';
    throw err;
  }
}

function retryable(error: unknown): boolean {
  if (isAbortError(error)) return false;
  return !(error instanceof ApiError) || error.status === 0 || error.status === 429 || error.status >= 500;
}

async function retry<T>(run: () => Promise<T>, canRetry = retryable, signal?: AbortSignal): Promise<T> {
  for (let attempt = 1; ; attempt += 1) {
    throwIfAborted(signal);
    try {
      return await run();
    } catch (error) {
      if (isAbortError(error) || attempt >= UPLOAD_ATTEMPTS || !canRetry(error)) throw error;
      await new Promise((resolve) => setTimeout(resolve, 500 * attempt));
    }
  }
}

async function putPart(
  path: string,
  number: number,
  body: Blob | ArrayBuffer,
  signal?: AbortSignal,
): Promise<void> {
  await retry(
    async () => {
      throwIfAborted(signal);
      const signed = await apiRequest<SignedPart>(`${path}/parts/${number}`, { method: 'POST' });
      throwIfAborted(signal);
      const response = await fetch(signed.url, {
        method: 'PUT',
        headers: signed.headers,
        body,
        credentials: 'omit',
        signal,
      });
      if (!response.ok) {
        throw new ApiError(response.status, t('error.uploadPart'));
      }
    },
    (error) => retryable(error) || (error instanceof ApiError && error.status === 403),
    signal,
  );
}

export async function uploadMedia(file: UploadFile, options?: UploadMediaOptions): Promise<MediaAsset> {
  let blob: Blob | undefined;
  let handle: FileHandle | undefined;
  let path: string | undefined;
  const signal = options?.signal;
  const onProgress = options?.onProgress;

  try {
    throwIfAborted(signal);
    if (Platform.OS === 'web') {
      blob = file.webFile;
      if (!blob) {
        const response = await fetch(file.uri, { signal });
        if (!response.ok) throw new ApiError(0, t('error.fileUnreadable'));
        blob = await response.blob();
      }
    } else {
      const uri = file.uri.includes('://') ? file.uri : `file://${file.uri}`;
      handle = new ExpoFile(uri).open(FileMode.ReadOnly);
    }
    const size = blob?.size ?? handle?.size;
    if (size == null) throw new ApiError(0, t('error.fileSizeUnreadable'));
    if (size <= 0) throw new ApiError(400, t('error.fileEmpty'));
    if (size > MAX_UPLOAD_BYTES) throw new ApiError(413, t('error.fileTooLarge'));

    onProgress?.(0.02);
    const session = await apiRequest<UploadSession>('/media/uploads/init', {
      method: 'POST',
      body: {
        filename: file.name,
        mime_type: file.mimeType.trim() || 'application/octet-stream',
        size_bytes: size,
      },
    });
    throwIfAborted(signal);
    path = `/media/uploads/${session.asset.id}`;
    const partBytes = session.part_bytes;
    if (!Number.isSafeInteger(partBytes) || partBytes <= 0 || partBytes > 16 * 1024 * 1024) {
      throw new ApiError(0, t('error.uploadInit'));
    }
    for (let offset = 0, number = 1; offset < size; offset += partBytes, number += 1) {
      throwIfAborted(signal);
      const end = Math.min(offset + partBytes, size);
      const body = blob ? blob.slice(offset, end) : await readPart(handle!, end - offset);
      await putPart(path, number, body, signal);
      onProgress?.(Math.min(0.95, end / size));
    }
    throwIfAborted(signal);
    const uploadPath = path;
    const completed = await retry(
      () => apiRequest<MediaAsset>(`${uploadPath}/complete`, { method: 'POST' }),
      retryable,
      signal,
    );
    onProgress?.(1);
    return completed;
  } catch (error) {
    if (path) {
      void apiRequest<void>(path, { method: 'DELETE' }).catch(() => undefined);
    }
    if (isAbortError(error)) {
      throw new ApiError(0, t('chat.uploadCancelled'), 'upload_cancelled');
    }
    if (error instanceof ApiError) throw error;
    throw new ApiError(0, t('error.uploadNetwork'));
  } finally {
    handle?.close();
  }
}
