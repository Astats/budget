import type { ReactNode } from 'react';

/** A page without navigation: loading, sign-in and errors before the app can be shown. */
export function FullScreen({ children }: { children: ReactNode }) {
  return (
    <main id="main" className="mx-auto flex min-h-dvh max-w-md flex-col justify-center p-4">
      {children}
    </main>
  );
}
