import test from 'node:test';
import assert from 'node:assert/strict';
import {
  computeBubbleImageFrame,
  computeCompressedTargetSize,
  DEFAULT_BUBBLE_IMAGE_FRAME,
} from '../src/lib/media/image-layout.ts';

test('computeCompressedTargetSize downscales only images exceeding maxLongEdge without upscaling', () => {
  assert.deepEqual(computeCompressedTargetSize(4032, 3024, 1920), { width: 1920 });
  assert.deepEqual(computeCompressedTargetSize(2160, 3840, 1920), { height: 1920 });
  assert.equal(computeCompressedTargetSize(1280, 960, 1920), null);
  assert.equal(computeCompressedTargetSize(undefined, undefined, 1920), null);
});

test('computeBubbleImageFrame preserves landscape, portrait, and square aspect ratios within bubble bounds', () => {
  assert.deepEqual(computeBubbleImageFrame(undefined, undefined), DEFAULT_BUBBLE_IMAGE_FRAME);

  const landscape = computeBubbleImageFrame(1600, 900);
  assert.equal(landscape.width, 236);
  assert.equal(landscape.height, 133);

  const portrait = computeBubbleImageFrame(900, 1600);
  assert.equal(portrait.height, 260);
  assert.equal(portrait.width, 146);

  const ultraTall = computeBubbleImageFrame(300, 3000);
  assert.ok(ultraTall.width >= 112);
  assert.ok(ultraTall.height <= 260);

  const ultraWide = computeBubbleImageFrame(3000, 300);
  assert.ok(ultraWide.height >= 96);
  assert.ok(ultraWide.width <= 236);
});
