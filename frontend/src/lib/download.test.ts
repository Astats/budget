import { afterEach, beforeEach, expect, it, vi } from 'vitest';

import { captureDownloads } from '@/testing/downloads';

import { saveFile } from './download';

beforeEach(() => {
  vi.useFakeTimers();
});

afterEach(() => {
  vi.useRealTimers();
});

it('saves through a Blob URL and gives it back afterwards', () => {
  const { files, openUrls } = captureDownloads();
  const content = new Blob(['a,b']);

  saveFile('x.csv', content);

  expect(files).toEqual([{ name: 'x.csv', content }]);
  expect(openUrls.size).toBe(1);
  vi.runAllTimers();
  expect(openUrls.size).toBe(0);
});
