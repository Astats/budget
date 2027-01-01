import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { beforeEach, expect, it } from 'vitest';

import { captureDownloads } from '@/testing/downloads';
import { problem } from '@/testing/msw/handlers';
import { FakeImports, IMPORT_ID, importRow } from '@/testing/msw/imports';
import { server } from '@/testing/msw/server';
import { renderApp } from '@/testing/render';
import { enableUploads } from '@/testing/uploads';

const FILE = new File(['date,kind'], 'march.csv', { type: 'text/csv' });

beforeEach(enableUploads);

async function choose(api: FakeImports, file = FILE) {
  server.use(...api.handlers);
  const { user } = renderApp('/import-export');
  const input = await screen.findByLabelText<HTMLInputElement>('CSV file');
  await user.upload(input, file);
  return { user, input };
}

async function openPreview(api: FakeImports) {
  const { user, input } = await choose(api);
  await user.click(screen.getByRole('button', { name: 'Preview' }));
  const preview = await screen.findByRole('region', { name: 'Preview of march.csv' });
  return { user, input, preview };
}

const count = (name: string) => screen.getByText(name, { selector: 'dt' }).nextElementSibling;

it('imports nothing before the user has seen the file and confirms', async () => {
  const api = new FakeImports();
  const { user, input } = await openPreview(api);

  expect(api.uploads).toEqual(['march.csv: 9 bytes']);
  expect(screen.getByRole('heading', { name: 'Preview of march.csv' })).toHaveFocus();
  expect(count('New rows')).toHaveTextContent('2');
  const row = screen.getByRole('row', { name: /note 2/ });
  expect(row).toHaveTextContent('-€12.50');
  expect(row).toHaveTextContent('Ready');
  expect(screen.getByText('The file has the format of this app.')).toBeInTheDocument();
  expect(screen.queryByLabelText('Create missing categories')).not.toBeInTheDocument();
  expect(api.commits).toEqual([]);

  await user.click(screen.getByRole('button', { name: 'Import 2 transactions' }));

  const done = await screen.findByText('2 transactions imported.');
  expect(done).toHaveFocus();
  expect(api.commits.map(({ options }) => options)).toEqual([
    { skipDuplicates: true, createMissingCategories: false },
  ]);
  expect(screen.queryByRole('region', { name: /^Preview of/ })).not.toBeInTheDocument();
  expect(input.files).toHaveLength(0);
  expect(api.deleted).toEqual([]);
});

it('shows what the options change, and sends them', async () => {
  const api = new FakeImports({
    format: 'monefy',
    summary: {
      valid: 2,
      duplicates: 1,
      invalid: 0,
      errors: 0,
      validWithoutCategory: 1,
      duplicatesWithoutCategory: 0,
    },
    newCategories: [{ kind: 'expense', name: 'Pets', onlyDuplicates: false }],
    rows: [
      importRow(2),
      importRow(3, { category: 'Pets', newCategory: true }),
      importRow(4, { duplicate: true }),
    ],
  });
  api.result = {
    imported: 3,
    skippedDuplicates: 0,
    skippedWithoutCategory: 0,
    createdCategories: 1,
  };
  const { user } = await openPreview(api);

  expect(screen.getByText(/Accounts are not imported/)).toBeInTheDocument();
  expect(count('New categories')).toHaveTextContent('1');
  expect(screen.getByRole('row', { name: /note 3/ })).toHaveTextContent('unknown category');
  expect(screen.getByRole('row', { name: /note 4/ })).toHaveTextContent('Skipped: duplicate');
  expect(screen.getByRole('button', { name: 'Import 1 transaction' })).toBeInTheDocument();

  await user.click(screen.getByLabelText('Create missing categories'));
  expect(screen.getByRole('row', { name: /note 3/ })).toHaveTextContent('Ready');
  await user.click(screen.getByLabelText('Skip duplicates'));
  await user.click(screen.getByRole('button', { name: 'Import 3 transactions' }));

  expect(await screen.findByText('3 transactions imported. New categories: 1.')).toBeVisible();
  expect(api.commits[0]?.options).toEqual({ skipDuplicates: false, createMissingCategories: true });
});

it('lists the errors and saves all of them as a file', async () => {
  const downloads = captureDownloads();
  const api = new FakeImports({
    summary: {
      valid: 0,
      duplicates: 0,
      invalid: 2,
      errors: 3,
      validWithoutCategory: 0,
      duplicatesWithoutCategory: 0,
    },
    rows: [],
    errors: [
      { row: 2, column: 'date', code: 'invalid' },
      { row: 3, column: 'row', code: 'too-many-cells' },
    ],
  });
  const { user } = await openPreview(api);

  const list = screen.getByRole('region', { name: 'Errors (3)' });
  expect(
    within(list)
      .getAllByRole('listitem')
      .map((item) => item.textContent),
  ).toEqual([
    'Row 2, date: This is not a date in the format of the file.',
    expect.stringMatching(/^Row 3, whole row: There are more cells/),
  ]);
  expect(screen.getByText(/^The first 2 errors/)).toBeInTheDocument();
  expect(screen.getByText(/nothing to import/)).toBeInTheDocument();
  const commit = screen.getByRole('button', { name: 'Import 0 transactions' });
  expect(commit).toHaveAttribute('aria-disabled', 'true');
  await user.click(commit);
  expect(api.commits).toEqual([]);

  await user.click(screen.getByRole('button', { name: 'Download errors' }));
  await waitFor(() => {
    expect(downloads.files.map(({ name }) => name)).toEqual([
      'budget-import-errors-2026-12-31.csv',
    ]);
  });
  api.nextFailure = problem(429, 'rate-limited');
  await user.click(screen.getByRole('button', { name: 'Download errors' }));
  expect(await screen.findByText(/^Too many requests/)).toBeInTheDocument();
});

it('names at most 20 missing categories', async () => {
  const api = new FakeImports({
    summary: {
      valid: 22,
      duplicates: 0,
      invalid: 0,
      errors: 0,
      validWithoutCategory: 22,
      duplicatesWithoutCategory: 0,
    },
    newCategories: Array.from({ length: 22 }, (_, i) => ({
      kind: 'expense',
      name: `C${String(i + 1)}`,
      onlyDuplicates: false,
    })),
  });
  await openPreview(api);

  expect(screen.getByText(/C19, C20 and 2 more$/)).toBeInTheDocument();
});

it('forgets the upload on "Cancel" and when another file is chosen', async () => {
  const api = new FakeImports();
  const { user, input } = await openPreview(api);

  await user.click(screen.getByRole('button', { name: 'Cancel' }));
  expect(input).toHaveFocus();
  expect(input.files).toHaveLength(0);
  await waitFor(() => {
    expect(api.deleted).toEqual([IMPORT_ID]);
  });

  await user.upload(input, FILE);
  await user.click(screen.getByRole('button', { name: 'Preview' }));
  await screen.findByRole('region', { name: 'Preview of march.csv' });
  await user.upload(input, new File(['x'], 'april.csv', { type: 'text/csv' }));
  expect(screen.queryByRole('region', { name: /^Preview of/ })).not.toBeInTheDocument();
  await waitFor(() => {
    expect(api.deleted).toHaveLength(2);
  });
});

it('says what is wrong with a file, and takes another', async () => {
  const api = new FakeImports();
  api.nextFailure = problem(422, 'csv-missing-columns');
  const { user, input } = await choose(api);
  await user.click(screen.getByRole('button', { name: 'Preview' }));

  const message = await screen.findByText(/^The first row must have the columns/);
  expect(message.closest('[aria-live="polite"]')).toContainElement(input);
  expect(input).toBeInvalid();

  await user.click(screen.getByRole('button', { name: 'Preview' }));
  expect(await screen.findByRole('region', { name: 'Preview of march.csv' })).toBeInTheDocument();
  expect(input).toBeValid();
});

it("doesn't send a file that is too large", async () => {
  const api = new FakeImports();
  const file = new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'large.csv', { type: 'text/csv' });
  const { user } = await choose(api, file);

  expect(screen.getByText('The file is larger than 5 MB.')).toBeInTheDocument();
  await user.click(screen.getByRole('button', { name: 'Preview' }));

  expect(api.uploads).toEqual([]);
});

it('after a lost answer, tries again with the same key', async () => {
  const api = new FakeImports();
  const { user } = await openPreview(api);
  const commit = screen.getByRole('button', { name: 'Import 2 transactions' });

  api.nextFailure = HttpResponse.error();
  await user.click(commit);
  expect(await screen.findByText(/^Something went wrong/)).toBeInTheDocument();
  await user.click(commit);
  await screen.findByText('2 transactions imported.');

  expect(api.commits).toHaveLength(2);
  expect(api.commits[0]?.key).toMatch(/^[\da-f-]{36}$/);
  expect(api.commits[1]?.key).toBe(api.commits[0]?.key);
});

it('takes no other file while an import is running', async () => {
  const api = new FakeImports();
  let answer: () => void = () => undefined;
  const { user, input } = await openPreview(api);
  server.use(
    http.post('*/api/v1/imports/:id/commit', async () => {
      await new Promise<void>((resolve) => (answer = resolve));
      return HttpResponse.json(api.result);
    }),
  );

  await user.click(screen.getByRole('button', { name: 'Import 2 transactions' }));
  await screen.findByText('Importing…');
  expect(input).toBeDisabled();
  expect(screen.getByRole('button', { name: 'Cancel' })).toBeDisabled();
  await user.click(screen.getByRole('button', { name: 'Preview' }));
  expect(api.deleted).toEqual([]);

  answer();
  await screen.findByText('2 transactions imported.');
  expect(input).toBeEnabled();
});

it('says that a preview has expired', async () => {
  const api = new FakeImports();
  const { user } = await openPreview(api);

  api.nextFailure = problem(404, 'not-found');
  await user.click(screen.getByRole('button', { name: 'Import 2 transactions' }));

  expect(await screen.findByText(/^This preview has expired/)).toBeInTheDocument();
});
