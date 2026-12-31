import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { useMe } from '@/api/account';
import { session } from '@/api/session';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';

export const WARNING_MS = 2 * 60_000;

/**
 * Warns before the session ends, and hides the data when it does, even if nobody touches the page.
 * It doesn't ask the server whether the session is really over: asking would extend it.
 */
export function SessionExpiry() {
  const { t, i18n } = useTranslation();
  const { data: me, refetch, isFetching } = useMe();
  const endsAt = me?.sessionEndsAt;
  // Both hold the end they apply to, so a new end makes them outdated without a reset.
  const [warnedAbout, setWarnedAbout] = useState<number>();
  const [limit, setLimit] = useState<number>();

  useEffect(() => {
    if (endsAt === undefined) return undefined;
    const end = () => {
      session.ended();
    };
    const left = endsAt - Date.now();
    const warnTimer = setTimeout(
      () => {
        setWarnedAbout(endsAt);
      },
      Math.max(0, left - WARNING_MS),
    );
    const endTimer = setTimeout(end, Math.max(0, left));
    // Timers may stand still while the device sleeps.
    const onVisible = () => {
      if (document.visibilityState === 'visible' && Date.now() >= endsAt) end();
    };
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      clearTimeout(warnTimer);
      clearTimeout(endTimer);
      document.removeEventListener('visibilitychange', onVisible);
    };
  }, [endsAt]);

  if (endsAt === undefined || warnedAbout !== endsAt) return null;

  const stay = async () => {
    const { data } = await refetch();
    // Still about to end: this is the absolute limit, which no request moves.
    if (data && data.sessionEndsAt - Date.now() <= WARNING_MS) setLimit(data.sessionEndsAt);
  };
  const time = new Intl.DateTimeFormat(i18n.language, { timeStyle: 'short' }).format(endsAt);
  const atLimit = limit === endsAt;
  return (
    <Alert className="m-4 mb-0 flex w-auto flex-wrap items-center justify-between gap-2">
      <AlertDescription>
        {t(atLimit ? 'session.limit' : 'session.expiring', { time })}
      </AlertDescription>
      {!atLimit && (
        <Button type="button" size="sm" disabled={isFetching} onClick={() => void stay()}>
          {t('session.stay')}
        </Button>
      )}
    </Alert>
  );
}
