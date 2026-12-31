import { Download } from 'lucide-react';
import type { ComponentProps } from 'react';
import { useTranslation } from 'react-i18next';

import { errorMessage } from '@/api/error-messages';
import { useExportTransactions } from '@/api/exports';
import type { TransactionQuery } from '@/api/transactions';
import { useToast } from '@/components/Toast';
import { Button } from '@/components/ui/button';

/** Saves the transactions that match `filter` as a CSV file. */
export function ExportButton({
  filter,
  label,
  variant,
}: {
  filter: TransactionQuery['filter'];
  label: string;
  variant?: ComponentProps<typeof Button>['variant'];
}) {
  const { t } = useTranslation();
  const toast = useToast();
  const { exportTransactions, isExporting } = useExportTransactions({
    onSuccess: () => {
      toast({ message: t('importExport.exported') });
    },
    onError: (error) => {
      toast({ message: errorMessage(t, error) });
    },
  });
  return (
    <Button
      type="button"
      variant={variant}
      // Not `disabled`: the button would lose the focus.
      aria-disabled={isExporting}
      className="aria-disabled:opacity-50"
      onClick={() => {
        if (!isExporting) exportTransactions(filter);
      }}
    >
      <Download aria-hidden /> {label}
    </Button>
  );
}
