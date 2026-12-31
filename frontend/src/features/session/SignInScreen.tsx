import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import type { SignedOutReason } from '@/api/session';

import { SignInCard } from './SignInCard';

/** Shown in place of any page while nobody is signed in. */
export function SignInScreen({ reason }: { reason: SignedOutReason | null }) {
  const { t } = useTranslation();
  const [params] = useSearchParams();
  // The backend redirects to `/?sign-in=failed` when the identity provider refuses or is down.
  const signInFailed = params.get('sign-in') === 'failed';

  let notice;
  if (reason) notice = { message: t(`session.${reason}`), isError: false };
  else if (signInFailed) notice = { message: t('session.signInFailed'), isError: true };

  return <SignInCard title={t('session.signInTitle')} text={t('app.tagline')} notice={notice} />;
}

/** `/signed-out`: where the identity provider returns to. Public, and calls no API. */
export function SignedOutPage() {
  const { t } = useTranslation();
  return <SignInCard title={t('session.signedOutTitle')} text={t('session.signedOutText')} />;
}
