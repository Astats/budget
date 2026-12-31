/** Some browsers start to read the content later than the click. Nothing tells when they are done. */
const READ_WITHIN_MS = 40_000;

/** Lets the browser save `content` as a file. */
export function saveFile(name: string, content: Blob): void {
  const url = URL.createObjectURL(content);
  const link = document.createElement('a');
  link.href = url;
  link.download = name;
  link.click();
  setTimeout(() => {
    URL.revokeObjectURL(url);
  }, READ_WITHIN_MS);
}

/** The name the server gave a file. It never contains anything a user typed. */
export function fileName(response: Response, fallback: string): string {
  const name = /filename="([\w.-]+)"/.exec(response.headers.get('Content-Disposition') ?? '');
  return name?.[1] ?? fallback;
}
