import { screen, waitFor } from '@testing-library/react';
import { delay, http, HttpResponse } from 'msw';
import { beforeEach, expect, it } from 'vitest';

import { captureDownloads } from '@/testing/downloads';
import { FakeCategories } from '@/testing/msw/categories';
import { problem } from '@/testing/msw/handlers';
import { server } from '@/testing/msw/server';
import { FakeTransactions } from '@/testing/msw/transactions';
import { renderApp } from '@/testing/render';

const EXPORT = '*/api/v1/exports/transactions.csv';
const DONE = 'Transactions exported. Your browser saves the file.';

let api: FakeTransactions;
let food: string;
let downloads: ReturnType<typeof captureDownloads>;

beforeEach(() => {
  const categories = new FakeCategories({ expense: ['Food'], income: ['Salary'] });
  api = new FakeTransactions();
  food = categories.get('Food').id;
  api.add({ categoryId: food, note: 'Lunch' });
  server.use(...categories.handlers, ...api.handlers);
  downloads = captureDownloads();
});

it('exports everything under the name the server chose, byte for byte', async () => {
  const { user } = renderApp('/import-export');

  await user.click(await screen.findByRole('button', { name: 'Export all' }));

  expect(await screen.findByText(DONE)).toBeInTheDocument();
  expect(api.exports).toEqual([{}]);
  expect(downloads.files).toHaveLength(1);
  expect(downloads.files[0]?.name).toBe('budget-transactions-2026-12-31.csv');
  // The byte order mark, which reading the answer as text would have removed.
  const bytes = new Uint8Array((await downloads.files[0]?.content?.arrayBuffer()) ?? []);
  expect([...bytes.subarray(0, 4)]).toEqual([0xef, 0xbb, 0xbf, 'd'.charCodeAt(0)]);
});

it('exports the current view with all its filters, also the search text', async () => {
  const { user } = renderApp(
    `/transactions?kind=expense&categories=${food}&period=custom&from=2026-12-01&page=1&size=25`,
  );
  await user.type(await screen.findByLabelText('Search notes'), 'lunch');
  await waitFor(() => {
    expect(api.queries.at(-1)?.filter.text).toBe('lunch');
  });

  await user.click(screen.getByRole('button', { name: 'Export current view' }));

  expect(await screen.findByText(DONE)).toBeInTheDocument();
  expect(api.exports).toEqual([
    { kind: 'expense', categoryIds: [food], dateFrom: '2026-12-01', text: 'lunch' },
  ]);
});

it('starts one export at a time and keeps the focus', async () => {
  let answer: () => void = () => undefined;
  let requests = 0;
  server.use(
    http.post(EXPORT, async () => {
      requests++;
      await new Promise<void>((resolve) => (answer = resolve));
      return new HttpResponse('x');
    }),
  );
  const { user } = renderApp('/import-export');
  const button = await screen.findByRole('button', { name: 'Export all' });

  await user.click(button);
  await waitFor(() => {
    expect(button).toHaveAttribute('aria-disabled', 'true');
  });
  await user.click(button);
  await delay(20);

  expect(requests).toBe(1);
  expect(button).toHaveFocus();
  answer();
  await screen.findByText(DONE);
  expect(button).toHaveAttribute('aria-disabled', 'false');
  // Without a name from the server.
  expect(downloads.files.map(({ name }) => name)).toEqual(['budget-transactions.csv']);
});

it('goes on when the user leaves the page, and says how it ended', async () => {
  let answer: (response: HttpResponse<string>) => void = () => undefined;
  let requests = 0;
  server.use(
    http.post(EXPORT, () => {
      requests++;
      return new Promise<HttpResponse<string>>((resolve) => (answer = resolve));
    }),
  );
  const { user } = renderApp('/import-export');
  await user.click(await screen.findByRole('button', { name: 'Export all' }));
  await waitFor(() => {
    expect(requests).toBe(1);
  });

  await user.click(screen.getByRole('link', { name: 'Transactions' }));
  const other = await screen.findByRole('button', { name: 'Export current view' });
  expect(other).toHaveAttribute('aria-disabled', 'true');
  await user.click(screen.getByRole('link', { name: 'Categories' }));
  await waitFor(() => {
    expect(other).not.toBeInTheDocument();
  });
  answer(problem(429, 'rate-limited') as HttpResponse<string>);

  expect(await screen.findByText(/^Too many requests/)).toBeInTheDocument();
  expect(requests).toBe(1);
});

it('says why it failed, and saves nothing', async () => {
  api.nextFailure = problem(429, 'rate-limited');
  const { user } = renderApp('/import-export');

  await user.click(await screen.findByRole('button', { name: 'Export all' }));

  expect(await screen.findByText(/^Too many requests/)).toBeInTheDocument();
  expect(downloads.files).toEqual([]);
});

it('saves nothing if the connection breaks halfway', async () => {
  server.use(
    http.post(EXPORT, () => {
      const half = new ReadableStream({
        start(controller) {
          controller.enqueue(new TextEncoder().encode('date,note\r\n2026-12'));
          controller.error(new TypeError('terminated'));
        },
      });
      return new HttpResponse(half, { headers: { 'Content-Type': 'text/csv' } });
    }),
  );
  const { user } = renderApp('/import-export');

  await user.click(await screen.findByRole('button', { name: 'Export all' }));

  expect(await screen.findByText(/^Something went wrong/)).toBeInTheDocument();
  expect(downloads.files).toEqual([]);
});
