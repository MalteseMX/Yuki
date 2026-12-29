export interface ImageFrame {
  width: number;
  height: number;
}

export interface BubbleImageBounds {
  maxWidth?: number;
  maxHeight?: number;
  minWidth?: number;
  minHeight?: number;
}

export const DEFAULT_BUBBLE_IMAGE_FRAME: ImageFrame = { width: 220, height: 180 };

export function computeCompressedTargetSize(
  width?: number,
  height?: number,
  maxLongEdge = 1920,
): { width?: number; height?: number } | null {
  if (!width || !height || width <= 0 || height <= 0) return null;
  if (Math.max(width, height) <= maxLongEdge) return null;
  if (width >= height) {
    return { width: maxLongEdge };
  }
  return { height: maxLongEdge };
}

export function computeBubbleImageFrame(
  width?: number,
  height?: number,
  bounds?: BubbleImageBounds,
): ImageFrame {
  if (
    !width ||
    !height ||
    width <= 0 ||
    height <= 0 ||
    !Number.isFinite(width) ||
    !Number.isFinite(height)
  ) {
    return DEFAULT_BUBBLE_IMAGE_FRAME;
  }

  const maxW = bounds?.maxWidth ?? 236;
  const maxH = bounds?.maxHeight ?? 260;
  const minW = bounds?.minWidth ?? 112;
  const minH = bounds?.minHeight ?? 96;

  const ratio = width / height;
  let w = maxW;
  let h = w / ratio;

  if (h > maxH) {
    h = maxH;
    w = h * ratio;
  }
  if (w < minW) {
    w = minW;
    h = Math.min(maxH, Math.max(minH, w / ratio));
  }
  if (h < minH) {
    h = minH;
    w = Math.min(maxW, Math.max(minW, h * ratio));
  }

  return { width: Math.round(w), height: Math.round(h) };
}
