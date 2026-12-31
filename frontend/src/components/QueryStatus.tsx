import type { UseQueryResult } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';

import { errorMessage } from '@/api/error-messages';
import { Button } from '@/components/ui/button';

/** Stands in for data that is not there yet: "Loading…", or why it failed and a way to try again. */
export function QueryStatus({ query }: { query: UseQueryResult }) {
  const { t } = useTranslation();
  if (!query.isError) return <p role="status">{t('app.loading')}</p>;
  return (
    <div className="grid justify-items-start gap-4">
      <p role="alert">{errorMessage(t, query.error)}</p>
      <Button type="button" onClick={() => void query.refetch()}>
        {t('common.tryAgain')}
      </Button>
    </div>
  );
}
