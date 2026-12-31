import { vi } from 'vitest';

/** Records what the app gives the browser to save. jsdom has neither Blob URLs nor downloads. */
export function captureDownloads() {
  const files: { name: string; content: Blob | undefined }[] = [];
  /** Blob URLs that nobody has revoked yet. */
  const openUrls = new Map<string, Blob>();
  let count = 0;
  URL.createObjectURL = (content) => {
    const url = `blob:test/${String(++count)}`;
    openUrls.set(url, content as Blob);
    return url;
  };
  URL.revokeObjectURL = (url) => {
    openUrls.delete(url);
  };
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
    this: HTMLAnchorElement,
  ) {
    files.push({ name: this.download, content: openUrls.get(this.href) });
  });
  return { files, openUrls };
}
