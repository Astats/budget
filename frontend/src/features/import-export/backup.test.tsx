import { screen, waitFor } from '@testing-library/react';
import { delay, http, HttpResponse } from 'msw';
import { beforeEach, expect, it } from 'vitest';

import { MAX_BACKUP_BYTES, type RestoreResult } from '@/api/backup';
import { captureDownloads } from '@/testing/downloads';
import { problem, settingsResponse } from '@/testing/msw/handlers';
import { server } from '@/testing/msw/server';
import { renderApp } from '@/testing/render';
import { sendableFile } from '@/testing/uploads';

const EXPORT = '*/api/v1/account/export';
const RESTORE = '*/api/v1/account/restore';
const FILE = sendableFile('{"version":1}', 'backup.json', 'application/json');
const RESULT: RestoreResult = {
  addedCategories: 2,
  updatedCategories: 1,
  addedTransactions: 30,
  updatedTransactions: 4,
};
const DONE = 'Backup restored. Transactions: 30 added, 4 updated. Categories: 2 added, 1 updated.';

let downloads: ReturnType<typeof captureDownloads>;
/** Mode, content type and content of each restore. */
let restores: (string | null)[][];
let failure: Response | undefined;

beforeEach(() => {
  downloads = captureDownloads();
  restores = [];
  failure = undefined;
  server.use(
    http.get(
      EXPORT,
      () =>
        failure ??
        new HttpResponse('{"version":1}', {
          headers: {
            'Content-Type': 'application/json',
            'Content-Disposition': 'attachment; filename="budget-account-2027-01-01.json"',
          },
        }),
    ),
    http.post(RESTORE, async ({ request }) => {
      restores.push([
        new URL(request.url).searchParams.get('mode'),
        request.headers.get('Content-Type'),
        await request.text(),
      ]);
      return failure ?? HttpResponse.json(RESULT);
    }),
  );
});

async function choose(file = FILE) {
  const view = renderApp('/import-export');
  const input = await screen.findByLabelText<HTMLInputElement>('Backup file');
  await view.user.upload(input, file);
  return { ...view, input };
}

it('downloads the account under the name the server chose', async () => {
  const { user } = renderApp('/import-export');

  await user.click(await screen.findByRole('button', { name: 'Download backup' }));

  expect(await screen.findByText('Backup created. Your browser saves the file.')).toBeVisible();
  expect(downloads.files.map(({ name }) => name)).toEqual(['budget-account-2027-01-01.json']);
  expect(downloads.files[0]?.content?.size).toBe('{"version":1}'.length);
});

it('says why a download failed, and saves nothing', async () => {
  failure = problem(429, 'rate-limited');
  const { user } = renderApp('/import-export');

  await user.click(await screen.findByRole('button', { name: 'Download backup' }));

  expect(await screen.findByText(/^Too many requests/)).toBeInTheDocument();
  expect(downloads.files).toEqual([]);
});

it('merges unless the user wants something else, and loads the settings again', async () => {
  let settingsRead = 0;
  server.use(
    http.get('*/api/v1/settings', () => {
      settingsRead++;
      return settingsResponse({ baseCurrency: 'EUR', locale: 'en', theme: 'system' }, 0);
    }),
  );
  const { user, input } = await choose();
  await waitFor(() => {
    expect(settingsRead).toBe(1);
  });
  expect(screen.getByRole('radio', { name: 'Keep it and add the backup' })).toBeChecked();
  expect(screen.queryByLabelText('Type REPLACE to confirm')).not.toBeInTheDocument();

  await user.click(screen.getByRole('button', { name: 'Restore' }));

  expect(await screen.findByText(DONE)).toHaveFocus();
  expect(restores).toEqual([['merge', 'application/json', '{"version":1}']]);
  expect(input.files).toHaveLength(0);
  expect(screen.getByRole('button', { name: 'Restore' })).toHaveAttribute('aria-disabled', 'true');
  expect(settingsRead).toBe(2);
});

it('replaces only after the typed confirmation, and offers the current data first', async () => {
  const { user } = await choose();
  await user.click(screen.getByRole('radio', { name: 'Replace it with the backup' }));
  const submit = screen.getByRole('button', { name: 'Replace my data' });

  await user.click(submit);
  await user.type(screen.getByLabelText('Type REPLACE to confirm'), 'replace{Enter}');
  expect(submit).toHaveAttribute('aria-disabled', 'true');
  expect(restores).toEqual([]);

  await user.click(screen.getByRole('button', { name: 'Download current data' }));
  await waitFor(() => {
    expect(downloads.files).toHaveLength(1);
  });

  await user.clear(screen.getByLabelText('Type REPLACE to confirm'));
  await user.type(screen.getByLabelText('Type REPLACE to confirm'), 'REPLACE');
  await user.click(submit);

  expect(await screen.findByText(DONE)).toBeVisible();
  expect(restores).toEqual([['replace', 'application/json', '{"version":1}']]);
  // The next one is harmless again.
  expect(screen.getByRole('radio', { name: 'Keep it and add the backup' })).toBeChecked();
});

it('forgets the confirmation when the mode changes', async () => {
  const { user } = await choose();
  await user.click(screen.getByRole('radio', { name: 'Replace it with the backup' }));
  await user.type(screen.getByLabelText('Type REPLACE to confirm'), 'REPLACE');
  await user.click(screen.getByRole('radio', { name: 'Keep it and add the backup' }));
  await user.click(screen.getByRole('radio', { name: 'Replace it with the backup' }));

  expect(screen.getByLabelText('Type REPLACE to confirm')).toHaveValue('');
});

it.each([
  [problem(400, 'malformed-json'), 'This is not a backup file, or a part of it is missing.'],
  [
    problem(400, 'validation-failed', [{ field: 'transactions[12].date', code: 'invalid' }]),
    'This is not a backup file, or it was changed: the value “transactions[12].date” is not valid.',
  ],
  [problem(413, 'payload-too-large'), 'The file is larger than 20 MB.'],
  [problem(422, 'export-version-unsupported'), /^A newer version of the app made this file/],
  [problem(422, 'export-too-large'), /^This backup has more than 5,000 categories/],
  [problem(422, 'export-inconsistent'), /^The parts of this file do not fit together/],
  [problem(500, 'internal-error'), /^Something went wrong/],
])('says what is wrong with a file (%#)', async (answer, message) => {
  failure = answer;
  const { user, input } = await choose();

  await user.click(screen.getByRole('button', { name: 'Restore' }));

  expect(await screen.findByText(message)).toBeVisible();
  expect(input).toBeInvalid();
  await user.upload(input, new File(['{"a":1}'], 'other.json', { type: 'application/json' }));
  expect(screen.queryByText(message)).not.toBeInTheDocument();
});

it('does not send a file that is too large', async () => {
  const large = new File(['{}'], 'large.json', { type: 'application/json' });
  Object.defineProperty(large, 'size', { value: MAX_BACKUP_BYTES + 1 });
  const { user } = await choose(large);

  expect(screen.getByText('The file is larger than 20 MB.')).toBeVisible();
  await user.click(screen.getByRole('button', { name: 'Restore' }));
  expect(restores).toEqual([]);
});

it('restores one file at a time', async () => {
  let answer: () => void = () => undefined;
  server.use(
    http.post(RESTORE, async () => {
      restores.push([]);
      await new Promise<void>((resolve) => (answer = resolve));
      return HttpResponse.json(RESULT);
    }),
  );
  const { user } = await choose();
  const submit = screen.getByRole('button', { name: 'Restore' });

  await user.click(submit);
  expect(await screen.findByText(/^Restoring…/)).toBeVisible();
  await user.click(submit);
  await delay(20);

  expect(restores).toHaveLength(1);
  answer();
  expect(await screen.findByText(DONE)).toBeVisible();
});
