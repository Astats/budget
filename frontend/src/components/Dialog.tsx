import { useId, useLayoutEffect, useRef, type ReactNode } from 'react';

/**
 * A modal dialog that is open while it is rendered. The native element traps the focus, makes the
 * page behind it inert and gives the focus back, without injected styles (BUILD_PLAN §6.3).
 */
export function Dialog({
  title,
  onClose,
  children,
}: {
  title: string;
  onClose: () => void;
  children: ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  // A layout effect, because its cleanup runs while the element is still in the page: closing it
  // later would not return the focus to the button that opened it.
  useLayoutEffect(() => {
    const dialog = ref.current;
    dialog?.showModal();
    return () => {
      dialog?.close();
    };
  }, []);
  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      className="m-auto w-[calc(100%-2rem)] max-w-lg rounded-xl border bg-popover p-4 text-popover-foreground shadow-lg backdrop:bg-black/50"
      onCancel={(event) => {
        // Escape. The caller closes the dialog by no longer rendering it.
        event.preventDefault();
        onClose();
      }}
    >
      <h2 id={titleId} className="mb-4 text-lg font-medium break-words">
        {title}
      </h2>
      {children}
    </dialog>
  );
}
