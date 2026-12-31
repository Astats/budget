import { WifiOff } from 'lucide-react';
import { useId, useLayoutEffect, useRef, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';

import { useOnline } from '@/hooks/useOnline';

/**
 * Shows the offline screen instead of the app while there is no connection (BUILD_PLAN N1). The app is
 * only hidden, not removed, so that a form keeps what was typed and the session still ends in time.
 */
export function OfflineBoundary({ children }: { children: ReactNode }) {
  const { t } = useTranslation();
  const offline = !useOnline();
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const textId = useId();

  const focused = useRef<Element | null>(null);

  /*
   * A modal dialog, because one of the app's own dialogs can be open, and would make anything but a
   * newer dialog inert. The focus can only return once the app is visible again, so not in a cleanup
   * function, and not by itself: the dialog forgets where it was when it has to be opened twice.
   */
  useLayoutEffect(() => {
    const dialog = ref.current;
    if (!dialog || dialog.open === offline) return;
    if (offline) {
      focused.current = document.activeElement;
      dialog.showModal();
    } else {
      dialog.close();
      if (focused.current instanceof HTMLElement) focused.current.focus();
    }
  }, [offline]);

  return (
    <>
      <div hidden={offline}>{children}</div>
      <dialog
        ref={ref}
        aria-labelledby={titleId}
        aria-describedby={textId}
        className="m-0 h-dvh max-h-none w-full max-w-none bg-background p-4 text-foreground outline-none open:grid open:place-content-center"
        onCancel={(event) => {
          event.preventDefault();
        }}
        onClose={() => {
          // Chrome closes a dialog at the second Escape, whatever `onCancel` does.
          if (offline) ref.current?.showModal();
        }}
      >
        <div className="grid max-w-md justify-items-center gap-3 text-center">
          <WifiOff aria-hidden className="size-10 text-muted-foreground" />
          <h1 id={titleId} className="text-xl font-semibold">
            {t('offline.title')}
          </h1>
          <p id={textId} className="text-muted-foreground">
            {t('offline.text')}
          </p>
        </div>
      </dialog>
    </>
  );
}
