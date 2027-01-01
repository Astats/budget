import { File as NodeFile } from 'node:buffer';

import { vi } from 'vitest';

/**
 * Lets the app send files in tests. Node's `fetch` doesn't understand the forms and files of jsdom, and Vitest,
 * which should translate them, can't read files of this jsdom version. The content isn't sent, only name and size.
 */
export async function enableUploads(): Promise<void> {
  const nodeForm = await new Response(new URLSearchParams()).formData();
  const NodeFormData = nodeForm.constructor as typeof FormData;
  vi.stubGlobal(
    'FormData',
    class extends NodeFormData {
      override append(name: string, value: string | Blob): void {
        if (!(value instanceof File)) throw new TypeError('expected a file');
        const text = `${String(value.size)} bytes`;
        super.append(name, new NodeFile([text], value.name) as unknown as Blob);
      }
    },
  );
}
