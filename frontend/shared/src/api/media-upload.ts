import { translate as t } from '../i18n/index.ts';
import type { MediaAsset } from '../types/api.ts';
import { ApiError, type YukiHttpClient } from './http-client.ts';

const MAX_UPLOAD_BYTES = 2 * 1024 * 1024 * 1024;
const UPLOAD_ATTEMPTS = 3;

export interface UploadFileInput {
  blob: Blob;
  name: string;
  mimeType: string;
}

export interface UploadMediaOptions {
  onProgress?: (fraction: number) => void;
  signal?: AbortSignal;
}

interface UploadSession {
  asset: MediaAsset;
  partBytes: number;
}

interface SignedPart {
  url: string;
  headers: Record<string, string>;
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

async function retry<T>(
  run: () => Promise<T>,
  canRetry = retryable,
  signal?: AbortSignal,
): Promise<T> {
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

export async function uploadBlobMedia(
  client: YukiHttpClient,
  file: UploadFileInput,
  options?: UploadMediaOptions,
): Promise<MediaAsset> {
  let path: string | undefined;
  const signal = options?.signal;
  const onProgress = options?.onProgress;

  try {
    throwIfAborted(signal);
    const size = file.blob.size;
    if (size <= 0) throw new ApiError(400, t('error.fileEmpty'));
    if (size > MAX_UPLOAD_BYTES) throw new ApiError(413, t('error.fileTooLarge'));

    onProgress?.(0.02);
    const session = await client.request<UploadSession>('/media/uploads/init', {
      method: 'POST',
      body: {
        filename: file.name,
        mimeType: file.mimeType.trim() || 'application/octet-stream',
        sizeBytes: size,
      },
      signal,
    });
    throwIfAborted(signal);

    path = `/media/uploads/${session.asset.id}`;
    const partBytes = session.partBytes;
    if (!Number.isSafeInteger(partBytes) || partBytes <= 0 || partBytes > 16 * 1024 * 1024) {
      throw new ApiError(0, t('error.uploadInit'));
    }

    for (let offset = 0, number = 1; offset < size; offset += partBytes, number += 1) {
      throwIfAborted(signal);
      const end = Math.min(offset + partBytes, size);
      const chunk = file.blob.slice(offset, end);
      const uploadPath = path;
      await retry(
        async () => {
          throwIfAborted(signal);
          const signed = await client.request<SignedPart>(`${uploadPath}/parts/${number}`, {
            method: 'POST',
            signal,
          });
          throwIfAborted(signal);
          const response = await client.rawFetch(signed.url, {
            method: 'PUT',
            headers: signed.headers,
            body: chunk,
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
      onProgress?.(Math.min(0.95, end / size));
    }

    throwIfAborted(signal);
    const uploadPath = path;
    const completed = await retry(
      () => client.request<MediaAsset>(`${uploadPath}/complete`, { method: 'POST', signal }),
      retryable,
      signal,
    );
    onProgress?.(1);
    return completed;
  } catch (error) {
    if (path) {
      void client.request<void>(path, { method: 'DELETE' }).catch(() => undefined);
    }
    if (isAbortError(error)) {
      throw new ApiError(0, t('chat.uploadCancelled'), 'upload_cancelled');
    }
    if (error instanceof ApiError) throw error;
    throw new ApiError(0, t('error.uploadNetwork'));
  }
}
