import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildMediaCacheFilename,
  formatByteSize,
  sanitizeMediaFilename,
} from '../src/lib/storage/media-cache-utils.ts';

test('formatByteSize formats B, KB, MB, and GB cleanly', () => {
  assert.equal(formatByteSize(0), '0 B');
  assert.equal(formatByteSize(-10), '0 B');
  assert.equal(formatByteSize(512), '512 B');
  assert.equal(formatByteSize(1536), '1.5 KB');
  assert.equal(formatByteSize(12.4 * 1024 * 1024), '12.4 MB');
  assert.equal(formatByteSize(1.5 * 1024 * 1024 * 1024), '1.5 GB');
});

test('buildMediaCacheFilename produces stable collision-safe cache names', () => {
  assert.equal(buildMediaCacheFilename('abc-123', 'thumb'), 'abc-123_thumb.jpg');
  assert.equal(buildMediaCacheFilename('abc-123', 'full', 'photo.png'), 'abc-123_full.png');
  assert.equal(
    buildMediaCacheFilename('12345678-90ab-cdef', 'file', '../报告 2026.pdf'),
    '12345678-90ab-cd_报告_2026.pdf',
  );
  assert.equal(sanitizeMediaFilename('...'), 'attachment');
});
