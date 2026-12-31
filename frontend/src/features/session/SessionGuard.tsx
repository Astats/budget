import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';

import { useMe } from '@/api/account';
import { errorMessage } from '@/api/error-messages';
import { useSessionState } from '@/api/session';
import { FullScreen } from '@/components/layout/FullScreen';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';

import { SignInScreen } from './SignInScreen';

/**
 * Renders the app only while the server says that somebody is signed in. This is for the user's
 * convenience; what protects the data is that every API call needs the session.
 */
export function SessionGuard({ children }: { children: ReactNode }) {
  const { t } = useTranslation();
  const state = useSessionState();
  if (state.status === 'signed-out') return <SignInScreen reason={state.reason} />;
  if (state.status === 'leaving') return <Status text={t('session.signingOut')} />;
  return <WhenSignedIn>{children}</WhenSignedIn>;
}

function WhenSignedIn({ children }: { children: ReactNode }) {
  const { t } = useTranslation();
  const me = useMe();
  if (me.data) return children;
  if (!me.isError) return <Status text={t('app.loading')} />;
  return (
    <FullScreen>
      <Alert variant="destructive">
        <AlertDescription>{errorMessage(t, me.error)}</AlertDescription>
      </Alert>
      <Button type="button" className="mt-4" onClick={() => void me.refetch()}>
        {t('common.tryAgain')}
      </Button>
    </FullScreen>
  );
}

function Status({ text }: { text: string }) {
  return (
    <FullScreen>
      <p role="status" className="text-center">
        {text}
      </p>
    </FullScreen>
  );
}
