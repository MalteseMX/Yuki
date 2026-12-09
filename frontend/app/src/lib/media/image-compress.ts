import { ImageManipulator, SaveFormat } from 'expo-image-manipulator';
import { Platform } from 'react-native';
import { computeCompressedTargetSize } from '@/lib/media/image-layout';

export interface PrepareImageInput {
  uri: string;
  filename: string;
  mimeType: string;
  width?: number;
  height?: number;
  webFile?: File;
  originalQuality: boolean;
}

export interface PreparedImage {
  uri: string;
  filename: string;
  mimeType: string;
  width?: number;
  height?: number;
  webFile?: File;
}

const STANDARD_MAX_LONG_EDGE = 1920;
const STANDARD_JPEG_QUALITY = 0.82;

function ensureJpgExtension(filename: string): string {
  const trimmed = filename.trim() || `image-${Date.now()}.jpg`;
  if (/\.(jpe?g)$/i.test(trimmed)) return trimmed;
  const stripped = trimmed.replace(/\.[a-z0-9]{2,5}$/i, '');
  return `${stripped || 'image'}.jpg`;
}

/**
 * Compresses and downscales picked images in Standard mode (default),
 * or preserves the untouched file in Original Quality mode.
 * Always extracts final pixel width/height when available so message bubbles
 * can reserve exact aspect-ratio placeholders with zero layout shift.
 */
export async function prepareImageForUpload(input: PrepareImageInput): Promise<PreparedImage> {
  const isGif = input.mimeType.toLowerCase() === 'image/gif';
  if (input.originalQuality || Platform.OS === 'web' || isGif) {
    return {
      uri: input.uri,
      filename: input.filename,
      mimeType: input.mimeType,
      width: input.width,
      height: input.height,
      webFile: input.webFile,
    };
  }

  try {
    const ctx = ImageManipulator.manipulate(input.uri);
    const resizeTarget = computeCompressedTargetSize(
      input.width,
      input.height,
      STANDARD_MAX_LONG_EDGE,
    );
    if (resizeTarget) {
      ctx.resize(resizeTarget);
    }
    const rendered = await ctx.renderAsync();
    const saved = await rendered.saveAsync({
      compress: STANDARD_JPEG_QUALITY,
      format: SaveFormat.JPEG,
    });
    const outWidth = saved.width || rendered.width || input.width;
    const outHeight = saved.height || rendered.height || input.height;
    try {
      rendered.release();
      ctx.release();
    } catch {
      // ignore native release errors
    }
    return {
      uri: saved.uri,
      filename: ensureJpgExtension(input.filename),
      mimeType: 'image/jpeg',
      width: outWidth,
      height: outHeight,
    };
  } catch {
    return {
      uri: input.uri,
      filename: input.filename,
      mimeType: input.mimeType,
      width: input.width,
      height: input.height,
      webFile: input.webFile,
    };
  }
}
