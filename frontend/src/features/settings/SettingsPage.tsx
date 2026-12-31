import { useState, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';

import {
  DELETE_CONFIRMATION,
  useDeleteAccount,
  useReplaceSettings,
  useSettings,
  type Settings,
  type VersionedSettings,
} from '@/api/account';
import { errorMessage, fieldErrorMessages } from '@/api/error-messages';
import { ApiError } from '@/api/errors';
import { Field, NativeSelect } from '@/components/form/Field';
import { PageHeader } from '@/components/layout/PageHeader';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { LOCALE_OPTIONS } from '@/i18n';
import { CURRENCIES } from '@/lib/currencies';
import { isTheme, THEMES } from '@/lib/theme';

/** The current value is always offered, also if this version of the app doesn't know it. */
function withCurrent(options: readonly string[], current: string): readonly string[] {
  return options.includes(current) ? options : [current, ...options];
}

function PreferencesForm({ current }: { current: VersionedSettings }) {
  const { t, i18n } = useTranslation();
  const replace = useReplaceSettings();
  const { refetch, isFetching } = useSettings();
  // Only what the user changed, so that everything else shows the latest known value.
  const [changes, setChanges] = useState<Partial<Settings>>({});
  const values = { ...current.settings, ...changes };

  const change = (next: Partial<Settings>) => {
    replace.reset();
    setChanges({ ...changes, ...next });
  };
  const onSubmit = (event: SyntheticEvent) => {
    event.preventDefault();
    replace.mutate(
      { settings: values, etag: current.etag },
      {
        onSuccess: () => {
          setChanges({});
        },
      },
    );
  };
  const reload = async () => {
    await refetch();
    setChanges({});
    replace.reset();
  };

  const conflict = replace.error instanceof ApiError && replace.error.status === 412;
  const fieldErrors = fieldErrorMessages(t, replace.error);
  const currencyNames = new Intl.DisplayNames(i18n.language, { type: 'currency' });
  const languageNames = new Intl.DisplayNames(i18n.language, { type: 'language' });

  return (
    <form className="grid gap-4" onSubmit={onSubmit}>
      <Field
        label={t('settings.baseCurrency')}
        hint={t('settings.baseCurrencyHint')}
        error={fieldErrors.baseCurrency}
      >
        {(control) => (
          <NativeSelect
            {...control}
            value={values.baseCurrency}
            onChange={(event) => {
              change({ baseCurrency: event.target.value });
            }}
          >
            {withCurrent(CURRENCIES, values.baseCurrency).map((code) => (
              <option key={code} value={code}>
                {code} — {currencyNames.of(code)}
              </option>
            ))}
          </NativeSelect>
        )}
      </Field>
      <Field label={t('settings.language')} error={fieldErrors.locale}>
        {(control) => (
          <NativeSelect
            {...control}
            value={values.locale}
            onChange={(event) => {
              change({ locale: event.target.value });
            }}
          >
            {withCurrent(LOCALE_OPTIONS, current.settings.locale).map((locale) => (
              <option key={locale} value={locale}>
                {languageNames.of(locale)}
              </option>
            ))}
          </NativeSelect>
        )}
      </Field>
      <Field label={t('settings.theme')} error={fieldErrors.theme}>
        {(control) => (
          <NativeSelect
            {...control}
            value={values.theme}
            onChange={(event) => {
              if (isTheme(event.target.value)) change({ theme: event.target.value });
            }}
          >
            {THEMES.map((theme) => (
              <option key={theme} value={theme}>
                {t(`settings.themes.${theme}`)}
              </option>
            ))}
          </NativeSelect>
        )}
      </Field>
      {replace.isError && (
        <Alert variant="destructive">
          <AlertDescription>
            {conflict ? t('settings.changedElsewhere') : errorMessage(t, replace.error)}
          </AlertDescription>
        </Alert>
      )}
      <div className="flex items-center gap-3">
        {conflict ? (
          <Button type="button" disabled={isFetching} onClick={() => void reload()}>
            {t('common.reload')}
          </Button>
        ) : (
          <Button type="submit" disabled={replace.isPending}>
            {t('common.save')}
          </Button>
        )}
        <p role="status" className="text-sm text-muted-foreground">
          {replace.isSuccess && t('settings.saved')}
        </p>
      </div>
    </form>
  );
}

function DeleteAccountForm() {
  const { t } = useTranslation();
  const deleteAccount = useDeleteAccount();
  const [typed, setTyped] = useState('');

  const onSubmit = (event: SyntheticEvent) => {
    event.preventDefault();
    // Browsers already block Enter while the button is disabled; deleting is worth a second check.
    if (typed === DELETE_CONFIRMATION && !deleteAccount.isPending) deleteAccount.mutate();
  };

  return (
    <form className="grid gap-4" onSubmit={onSubmit}>
      <Field label={t('settings.deleteConfirm', { word: DELETE_CONFIRMATION })}>
        {(control) => (
          <Input
            {...control}
            autoComplete="off"
            autoCapitalize="characters"
            value={typed}
            onChange={(event) => {
              setTyped(event.target.value);
            }}
          />
        )}
      </Field>
      {deleteAccount.isError && (
        <Alert variant="destructive">
          <AlertDescription>{errorMessage(t, deleteAccount.error)}</AlertDescription>
        </Alert>
      )}
      <Button
        type="submit"
        variant="destructive"
        className="justify-self-start"
        disabled={typed !== DELETE_CONFIRMATION || deleteAccount.isPending}
      >
        {t('settings.deleteSubmit')}
      </Button>
    </form>
  );
}

export function SettingsPage() {
  const { t } = useTranslation();
  const settings = useSettings();
  return (
    <>
      <PageHeader title={t('settings.title')} />
      <div className="grid items-start gap-4 md:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle>
              <h2>{t('settings.general')}</h2>
            </CardTitle>
          </CardHeader>
          <CardContent>
            {settings.data ? (
              <PreferencesForm current={settings.data} />
            ) : settings.isError ? (
              <div className="grid justify-items-start gap-4">
                <p role="alert">{errorMessage(t, settings.error)}</p>
                <Button type="button" onClick={() => void settings.refetch()}>
                  {t('common.tryAgain')}
                </Button>
              </div>
            ) : (
              <p role="status">{t('app.loading')}</p>
            )}
          </CardContent>
        </Card>
        <Card>
          <CardHeader>
            <CardTitle>
              <h2>{t('settings.deleteTitle')}</h2>
            </CardTitle>
            <CardDescription>{t('settings.deleteText')}</CardDescription>
          </CardHeader>
          <CardContent>
            <DeleteAccountForm />
          </CardContent>
        </Card>
      </div>
    </>
  );
}
