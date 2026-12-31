import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';

import { SIGN_IN_PATH } from '@/api/client';
import { FullScreen } from '@/components/layout/FullScreen';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { buttonVariants } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';

export function SignInCard({
  title,
  text,
  notice,
}: {
  title: string;
  text: string;
  notice?: { message: string; isError: boolean } | undefined;
}) {
  const { t } = useTranslation();
  useEffect(() => {
    document.title = `${title} · ${t('app.name')}`;
  }, [title, t]);
  return (
    <FullScreen>
      <Card>
        <CardHeader>
          <CardTitle>
            <h1 className="text-xl font-semibold">{title}</h1>
          </CardTitle>
          <CardDescription>{text}</CardDescription>
        </CardHeader>
        <CardContent className="grid gap-4">
          {notice && (
            <Alert variant={notice.isError ? 'destructive' : 'default'}>
              <AlertDescription>{notice.message}</AlertDescription>
            </Alert>
          )}
          {/* A link, not a router link: signing in leaves the SPA for the backend. */}
          <a href={SIGN_IN_PATH} className={buttonVariants({ size: 'lg' })}>
            {t('session.signIn')}
          </a>
        </CardContent>
      </Card>
    </FullScreen>
  );
}
