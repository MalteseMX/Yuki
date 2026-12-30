import { DEFAULT_API_BASE_URL } from '@yuki/core';
import { afterEach, describe, expect, it } from 'vitest';
import { getDefaultApiBaseUrl, getDefaultDisplayApiBaseUrl } from './api.ts';

describe('web API base URL defaults', () => {
  afterEach(() => {
    delete (window as unknown as Record<string, unknown>).__TAURI_INTERNALS__;
  });

  it('uses same-origin proxy in normal HTTP(S) browser environments', () => {
    expect(DEFAULT_API_BASE_URL).toBe('https://yuki.maltese.app');
    expect(getDefaultApiBaseUrl()).toBe('');
    expect(getDefaultDisplayApiBaseUrl()).toBe(window.location.origin);
  });

  it('falls back to unified DEFAULT_API_BASE_URL inside Tauri desktop runtime', () => {
    (window as unknown as Record<string, unknown>).__TAURI_INTERNALS__ = {};
    expect(getDefaultApiBaseUrl()).toBe('https://yuki.maltese.app');
    expect(getDefaultDisplayApiBaseUrl()).toBe('https://yuki.maltese.app');
  });
});
