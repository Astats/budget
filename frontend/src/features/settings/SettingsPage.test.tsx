import { screen, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';

import type { Settings } from '@/api/account';
import { readUiPrefs } from '@/lib/ui-prefs';
import { fixtures, problem, settingsResponse } from '@/testing/msw/handlers';
import { server } from '@/testing/msw/server';
import { renderApp } from '@/testing/render';

const URL = '*/api/v1/settings';
const currency = () => screen.getByLabelText('Base currency');
const save = () => screen.getByRole('button', { name: 'Save' });

async function renderSettings() {
  const app = renderApp('/settings');
  await screen.findByLabelText('Base currency');
  return app;
}

describe('settings', () => {
  it('saves all settings with the version it has read, and uses the new version next', async () => {
    const requests: { ifMatch: string | null; body: unknown }[] = [];
    server.use(
      http.put(URL, async ({ request }) => {
        const body = (await request.json()) as Settings;
        requests.push({ ifMatch: request.headers.get('If-Match'), body });
        return settingsResponse(body, requests.length);
      }),
    );
    const { user } = await renderSettings();

    await user.selectOptions(currency(), 'CHF');
    await user.click(save());
    expect(await screen.findByText('Settings saved.')).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Theme'), 'Dark');
    expect(screen.queryByText('Settings saved.')).not.toBeInTheDocument();
    await user.click(save());

    await waitFor(() => {
      expect(requests).toEqual([
        { ifMatch: '"0"', body: { baseCurrency: 'CHF', locale: 'en', theme: 'system' } },
        { ifMatch: '"1"', body: { baseCurrency: 'CHF', locale: 'en', theme: 'dark' } },
      ]);
    });
  });

  it('applies theme and language, and remembers them for the signed-out screens', async () => {
    server.use(
      http.get(URL, () =>
        settingsResponse({ ...fixtures.settings, theme: 'dark', locale: 'de-DE' }, 3),
      ),
    );
    await renderSettings();

    await waitFor(() => {
      expect(readUiPrefs()).toEqual({ theme: 'dark', locale: 'de-DE' });
    });
    expect(document.documentElement).toHaveClass('dark');
    expect(document.documentElement.lang).toBe('en'); // the texts are still English
    expect(await screen.findByRole('option', { name: 'EUR — Euro' })).toBeInTheDocument();
  });

  it('asks to reload when the settings were changed elsewhere', async () => {
    const { user } = await renderSettings();
    server.use(
      http.put(URL, () => problem(412, 'precondition-failed')),
      http.get(URL, () => settingsResponse({ ...fixtures.settings, baseCurrency: 'JPY' }, 7)),
    );

    await user.selectOptions(currency(), 'CHF');
    await user.click(save());

    expect(await screen.findByRole('alert')).toHaveTextContent('changed elsewhere');
    expect(currency()).toHaveValue('CHF');
    await user.click(screen.getByRole('button', { name: 'Reload' }));

    await waitFor(() => {
      expect(currency()).toHaveValue('JPY');
    });
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(save()).toBeEnabled();
  });

  it('shows a field error at its field', async () => {
    server.use(
      http.put(URL, () =>
        problem(400, 'validation-failed', [{ field: 'locale', code: 'invalid-format' }]),
      ),
    );
    const { user } = await renderSettings();

    await user.click(save());

    await waitFor(() => {
      expect(screen.getByLabelText('Language and region')).toHaveAccessibleDescription(
        'The format is not valid.',
      );
    });
    expect(currency()).toBeValid();
  });

  it('offers to try again when the settings cannot be loaded', async () => {
    server.use(http.get(URL, () => problem(500, 'internal-error'), { once: true }));
    const { user } = renderApp('/settings');

    await user.click(await screen.findByRole('button', { name: 'Try again' }));

    expect(await screen.findByLabelText('Base currency')).toHaveValue('EUR');
  });
});

describe('delete account', () => {
  const button = () => screen.getByRole('button', { name: 'Delete my account' });

  it('needs the typed word, then signs out', async () => {
    const bodies: unknown[] = [];
    server.use(
      http.delete('*/api/v1/account', async ({ request }) => {
        bodies.push(await request.json());
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const { user, queryClient } = await renderSettings();
    const confirm = screen.getByLabelText('Type DELETE to confirm');

    await user.type(confirm, 'delete{Enter}');
    expect(button()).toBeDisabled();
    await user.clear(confirm);
    await user.type(confirm, 'DELETE');
    await user.click(button());

    expect(await screen.findByRole('alert')).toHaveTextContent('all its data were deleted');
    expect(screen.getByRole('link', { name: 'Sign in' })).toBeInTheDocument();
    expect(queryClient.getQueryCache().getAll()).toEqual([]);
    expect(bodies).toEqual([{ confirm: 'DELETE' }]);
  });

  it('keeps the user signed in when it fails', async () => {
    server.use(http.delete('*/api/v1/account', () => problem(503, 'service-unavailable')));
    const { user } = await renderSettings();

    await user.type(screen.getByLabelText('Type DELETE to confirm'), 'DELETE');
    await user.click(button());

    expect(await screen.findByRole('alert')).toHaveTextContent('not available right now');
    expect(currency()).toBeInTheDocument();
  });
});
