import { X } from 'lucide-react';
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';

export interface Toast {
  message: string;
  action?: { label: string; onClick: () => void };
  /** Set it when the control the user just used goes away together with its page. */
  takeFocus?: boolean;
}

const SECONDS_SHOWN = 6;

const ToastContext = createContext<((toast: Toast) => void) | null>(null);

/** Returns a function that shows a message, also after the calling page is gone. */
export function useToast(): (toast: Toast) => void {
  const show = useContext(ToastContext);
  if (!show) throw new Error('ToastProvider is missing');
  return show;
}

/**
 * Shows one message at a time. One with an action stays until it is closed or replaced, because
 * nobody may be too slow to undo something (WCAG 2.2.1).
 */
export function ToastProvider({ children }: { children: ReactNode }) {
  const { t } = useTranslation();
  const [toast, setToast] = useState<Toast | null>(null);
  const ref = useRef<HTMLDivElement>(null);

  // A copy, so that the same message twice counts as two.
  const show = useCallback((next: Toast) => {
    setToast({ ...next });
  }, []);
  const close = useCallback(() => {
    // The focus would be lost with the toast.
    if (ref.current?.contains(document.activeElement)) document.getElementById('main')?.focus();
    setToast(null);
  }, []);

  useEffect(() => {
    if (!toast) return undefined;
    // The body has the focus when the focused element went away, such as the button of the last toast.
    if (toast.takeFocus || document.activeElement === document.body) {
      ref.current?.focus({ preventScroll: true });
    }
    if (toast.action) return undefined;
    const timer = setTimeout(close, SECONDS_SHOWN * 1000);
    return () => {
      clearTimeout(timer);
    };
  }, [toast, close]);

  return (
    <ToastContext.Provider value={show}>
      {children}
      {/* Always in the page: screen readers announce changes only in regions they already know. */}
      <div
        role="status"
        className="pointer-events-none fixed inset-x-0 bottom-20 z-50 mx-auto max-w-md px-4 lg:bottom-4"
      >
        {toast && (
          <div
            ref={ref}
            tabIndex={-1}
            className="pointer-events-auto flex items-center gap-3 rounded-lg border bg-popover px-3 py-2 text-sm text-popover-foreground shadow-lg outline-none"
          >
            <span className="min-w-0 flex-1 break-words">{toast.message}</span>
            {toast.action && (
              <Button type="button" size="sm" variant="outline" onClick={toast.action.onClick}>
                {toast.action.label}
              </Button>
            )}
            <Button
              type="button"
              size="icon-sm"
              variant="ghost"
              aria-label={t('common.close')}
              onClick={close}
            >
              <X aria-hidden />
            </Button>
          </div>
        )}
      </div>
    </ToastContext.Provider>
  );
}
