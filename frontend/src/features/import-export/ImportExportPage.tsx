import { useTranslation } from 'react-i18next';

import { PageHeader } from '@/components/layout/PageHeader';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';

import { AccountBackup } from './AccountBackup';
import { CsvImport } from './CsvImport';
import { ExportButton } from './ExportButton';

const EVERYTHING = {};

export function ImportExportPage() {
  const { t } = useTranslation();
  return (
    <>
      <PageHeader title={t('nav.importExport')} />
      <div className="grid items-start gap-4 md:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle>
              <h2>{t('importExport.exportTitle')}</h2>
            </CardTitle>
            <CardDescription>{t('importExport.exportText')}</CardDescription>
          </CardHeader>
          <CardContent>
            <ExportButton filter={EVERYTHING} label={t('importExport.exportAll')} />
          </CardContent>
        </Card>
        <CsvImport />
        <AccountBackup />
      </div>
    </>
  );
}
