import { useTranslation } from 'react-i18next';
import { useRegisterSW } from 'virtual:pwa-register/react';

import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { reloadPage } from '@/lib/navigation';

/**
 * Registers the service worker, and asks before a new version replaces the running one: that needs a
 * reload, which discards whatever is typed in a form.
 */
export function PwaUpdater() {
  const { t } = useTranslation();
  const {
    needRefresh: [needRefresh, setNeedRefresh],
    updateServiceWorker,
  } = useRegisterSW({
    // It took over because another tab asked for it. This one may have a half-filled form: ask again.
    onNeedReload: () => {
      setNeedRefresh(true);
    },
  });
  if (!needRefresh) return null;

  const update = async () => {
    const waiting = (await navigator.serviceWorker.getRegistration())?.waiting;
    if (!waiting) {
      reloadPage(); // already active
      return;
    }
    // Not `onNeedReload`: that never comes in a tab without a service worker, as after Ctrl+Shift+R.
    waiting.addEventListener('statechange', () => {
      if (waiting.state === 'activated') reloadPage();
    });
    await updateServiceWorker();
  };
  return (
    <Alert className="flex flex-wrap items-center justify-between gap-2 rounded-none border-x-0 border-t-0">
      <AlertDescription>{t('update.available')}</AlertDescription>
      <div className="flex gap-2">
        <Button type="button" size="sm" onClick={() => void update()}>
          {t('common.reload')}
        </Button>
        <Button
          type="button"
          size="sm"
          variant="outline"
          onClick={() => {
            setNeedRefresh(false);
          }}
        >
          {t('update.later')}
        </Button>
      </div>
    </Alert>
  );
}
