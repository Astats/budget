import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { delay, http } from 'msw';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { FakeCategories } from '@/testing/msw/categories';
import { problem } from '@/testing/msw/handlers';
import { server } from '@/testing/msw/server';
import { FakeTransactions } from '@/testing/msw/transactions';
import { renderApp } from '@/testing/render';

import { SORTS } from './list-params';

/** Shows the table instead of cards. */
function useLargeScreen() {
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: query === '(min-width: 48rem)',
    media: query,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
  }));
}

let api: FakeTransactions;
let food: string;
let salary: string;

beforeEach(() => {
  const categories = new FakeCategories({
    expense: ['Food', 'Other'],
    income: ['Salary', 'Other'],
  });
  api = new FakeTransactions();
  food = categories.get('Food').id;
  salary = categories.get('Salary').id;
  server.use(...categories.handlers, ...api.handlers);
});

afterEach(() => {
  vi.useRealTimers();
});

function addThree() {
  api.add({ categoryId: food, note: 'Lunch', amountMinor: 300, date: '2026-12-01' });
  api.add({ categoryId: food, note: 'Dinner', amountMinor: 100, date: '2026-12-02' });
  api.add({
    categoryId: salary,
    note: 'Pay',
    kind: 'income',
    amountMinor: 200,
    date: '2026-12-03',
  });
}

function addMany(count: number) {
  for (let i = 1; i <= count; i++) {
    api.add({ categoryId: food, note: `Note ${String(i)}`, date: '2026-12-01' });
  }
}

const status = (text: string) => screen.findByText(text);
const notes = () =>
  screen
    .getAllByText(/^(Lunch|Dinner|Pay)$/)
    .map(({ textContent }) => textContent)
    .join();
const showsNotes = (expected: string) =>
  waitFor(() => {
    expect(notes()).toBe(expected);
  });
const lastQuery = () => api.queries.at(-1);
const openCategories = (user: ReturnType<typeof renderApp>['user']) =>
  user.click(screen.getByText(/^Categories \(/));

describe('table on large screens', () => {
  beforeEach(useLargeScreen);

  it('sorts on the server and says how', async () => {
    addThree();
    const { user, router } = renderApp('/transactions');
    const header = (name: string) => screen.getByRole('columnheader', { name });
    await screen.findByRole('table', { name: 'Transactions' });
    await showsNotes('Pay,Dinner,Lunch');
    expect(header('Date')).toHaveAttribute('aria-sort', 'descending');
    expect(header('Amount')).not.toHaveAttribute('aria-sort');

    await user.click(screen.getByRole('button', { name: 'Amount' }));
    await showsNotes('Dinner,Pay,Lunch');
    expect(header('Amount')).toHaveAttribute('aria-sort', 'ascending');
    expect(header('Date')).not.toHaveAttribute('aria-sort');
    await user.click(screen.getByRole('button', { name: 'Amount' }));
    await showsNotes('Lunch,Pay,Dinner');
    expect(router.state.location.search).toBe('?sort=amount%2Cdesc');

    for (const name of ['Category', 'Type', 'Date']) {
      for (const direction of ['asc', 'desc']) {
        await user.click(screen.getByRole('button', { name }));
        await waitFor(() => {
          // Not the last request: an order seen before comes from the cache.
          expect(header(name)).toHaveAttribute('aria-sort', `${direction}ending`);
        });
      }
    }
    expect(new Set(api.queries.map(({ sort }) => sort))).toEqual(new Set(SORTS));
    expect(within(header('Note')).queryByRole('button')).toBeNull();
  });

  it('shows every property and links to the transaction', async () => {
    addThree();
    const { user } = renderApp('/transactions');

    const row = await screen.findByRole('row', { name: /Pay/ });
    expect(
      within(row)
        .getAllByRole('cell')
        .map((cell) => cell.textContent),
    ).toEqual(['Dec 3, 2026', 'Salary', 'Pay', 'Income', '+€2.00']);
    await user.click(within(row).getByRole('link', { name: 'Salary' }));
    expect(await screen.findByLabelText('Note')).toHaveValue('Pay');
  });
});

describe('sorting on small screens', () => {
  it('uses a list of choices', async () => {
    addThree();
    const { user } = renderApp('/transactions');
    await showsNotes('Pay,Dinner,Lunch');

    await user.selectOptions(screen.getByLabelText('Sort by'), 'Amount, highest first');

    await showsNotes('Lunch,Pay,Dinner');
  });
});

describe('filters', () => {
  it('filters by type and offers only its categories', async () => {
    addThree();
    const { user, router } = renderApp(`/transactions?categories=${food},${salary}`);
    await status('Showing 1–3 of 3');
    await openCategories(user);
    expect(screen.getByRole('checkbox', { name: 'Other (Income)' })).toBeInTheDocument();

    await user.selectOptions(screen.getByLabelText('Type'), 'Income');

    await showsNotes('Pay');
    expect(screen.queryByRole('checkbox', { name: 'Food' })).toBeNull();
    // The other type's category would match nothing.
    expect(lastQuery()?.filter).toEqual({ kind: 'income', categoryIds: [salary] });
    expect(router.state.location.search).toBe(`?kind=income&categories=${salary}`);
  });

  it('filters by several categories', async () => {
    addThree();
    const { user } = renderApp('/transactions');
    await status('Showing 1–3 of 3');
    await openCategories(user);

    await user.click(screen.getByRole('checkbox', { name: 'Food (Expense)' }));
    await showsNotes('Dinner,Lunch');
    await user.click(screen.getByRole('checkbox', { name: 'Salary (Income)' }));
    await showsNotes('Pay,Dinner,Lunch');
    expect(screen.getByText('Categories (2 selected)')).toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'Food (Expense)' }));
    await showsNotes('Pay');
  });

  it('filters by a preset period', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: new Date(2027, 0, 15) });
    addThree();
    api.add({ categoryId: food, note: 'January', date: '2027-01-02' });
    const { user } = renderApp('/transactions');
    await status('Showing 1–4 of 4');

    await user.selectOptions(screen.getByLabelText('Period'), 'Last month');

    await status('Showing 1–3 of 3');
    expect(lastQuery()?.filter).toEqual({ dateFrom: '2026-12-01', dateTo: '2026-12-31' });
  });

  it('applies custom dates only when they make sense', async () => {
    addThree();
    const { user } = renderApp('/transactions');
    await status('Showing 1–3 of 3');
    await user.selectOptions(screen.getByLabelText('Period'), 'Custom dates');
    const from = screen.getByLabelText('From');
    const to = screen.getByLabelText('To');
    const enter = (input: HTMLElement, value: string) =>
      act(async () => {
        fireEvent.change(input, { target: { value } });
        await delay(0);
      });

    await enter(from, '2026-12-02');
    await showsNotes('Pay,Dinner');
    const asked = api.queries.length;
    await enter(to, '0002-12-02'); // typing the year 2026
    await enter(to, '2026-12-01');
    expect(to).toHaveAccessibleDescription('This is before the first day.');
    await enter(to, '2036-12-02');
    expect(to).toHaveAccessibleDescription('Choose at most 10 years.');
    expect(api.queries).toHaveLength(asked);
    expect(notes()).toBe('Pay,Dinner'); // still the last dates that made sense
    await enter(to, '2026-12-02');
    await showsNotes('Dinner');
    expect(to).toBeValid();
    await enter(from, '');
    await showsNotes('Dinner,Lunch');
  });

  it('come from the address, and go back to nothing at once', async () => {
    addThree();
    const { user, router } = renderApp(
      '/transactions?kind=expense&period=custom&from=2026-12-02&sort=amount%2Casc',
    );
    await showsNotes('Dinner');
    expect(screen.getByLabelText('Type')).toHaveValue('expense');
    expect(screen.getByLabelText('From')).toHaveValue('2026-12-02');

    await user.click(screen.getByRole('button', { name: 'Reset filters' }));

    await showsNotes('Dinner,Pay,Lunch');
    expect(router.state.location.search).toBe('?sort=amount%2Casc');
  });

  it('says that nothing matches', async () => {
    addThree();
    renderApp('/transactions?period=custom&to=2020-01-01');

    expect(await status('No transactions match the filters.')).toHaveAttribute('role', 'status');
  });
});

describe('search in notes (SEC-W04)', () => {
  it('waits until typing stops, and never puts the text in the address', async () => {
    addThree();
    const { user, router } = renderApp('/transactions');
    const addresses: string[] = [];
    router.subscribe(({ location }) => addresses.push(JSON.stringify(location)));
    await status('Showing 1–3 of 3');

    await user.type(screen.getByLabelText('Search notes'), ' lunch ');
    await showsNotes('Lunch');

    expect(api.queries.map(({ filter }) => filter.text)).toEqual([undefined, 'lunch']);
    await user.selectOptions(screen.getByLabelText('Type'), 'Expense');
    await waitFor(() => {
      expect(lastQuery()?.filter).toEqual({ kind: 'expense', text: 'lunch' });
    });
    expect(addresses.length).toBeGreaterThan(0);
    expect(addresses.join()).not.toContain('lunch');
  });

  it('starts at the first page, as every other selection does', async () => {
    addMany(60);
    const { user } = renderApp('/transactions?size=25&page=2');
    await status('Showing 26–50 of 60');

    await user.type(screen.getByLabelText('Search notes'), 'note');
    await status('Showing 1–25 of 60');
    await user.click(screen.getByRole('button', { name: 'Next page' }));
    await status('Showing 26–50 of 60');
    await user.selectOptions(screen.getByLabelText('Type'), 'Expense');
    await status('Showing 1–25 of 60');
  });
});

describe('pages', () => {
  it('turn, load the next one ahead and keep the focus at the end', async () => {
    addMany(60);
    const { user, router } = renderApp('/transactions?size=25');
    await status('Showing 1–25 of 60');
    await waitFor(() => {
      expect(api.queries.map(({ page }) => page)).toEqual([0, 1]);
    });
    const next = screen.getByRole('button', { name: 'Next page' });
    expect(screen.getByRole('button', { name: 'Previous page' })).toHaveAttribute(
      'aria-disabled',
      'true',
    );

    await user.click(next);
    // From the cache, without waiting.
    expect(screen.getByText('Showing 26–50 of 60')).toBeInTheDocument();
    await waitFor(() => {
      expect(api.queries.map(({ page }) => page)).toEqual([0, 1, 2]);
    });
    await user.click(next);
    await status('Showing 51–60 of 60');
    expect(screen.getByText('Page 3 of 3')).toBeInTheDocument();
    expect(next).toHaveAttribute('aria-disabled', 'true');
    expect(next).toHaveFocus();
    await user.keyboard('{Enter}');
    expect(router.state.location.search).toBe('?page=3&size=25');
    expect(api.queries).toHaveLength(3);
  });

  it('keep the old rows until the new ones are there', async () => {
    addThree();
    const { user } = renderApp('/transactions');
    await showsNotes('Pay,Dinner,Lunch');
    let answer: () => void = () => undefined;
    api.beforeSearch = () => new Promise<void>((resolve) => (answer = resolve));

    await user.selectOptions(screen.getByLabelText('Type'), 'Income');
    await waitFor(() => {
      expect(api.queries).toHaveLength(2);
    });

    expect(notes()).toBe('Pay,Dinner,Lunch');
    expect(screen.getByRole('list', { name: 'Transactions' }).parentElement).toHaveAttribute(
      'aria-busy',
      'true',
    );
    answer();
    await showsNotes('Pay');
  });

  it('describe the rows shown, not those still to come', async () => {
    addMany(60);
    const { user } = renderApp('/transactions?size=25&kind=income');
    await status('No transactions match the filters.');
    const answers: (() => void)[] = [];
    api.beforeSearch = () => new Promise<void>((resolve) => answers.push(resolve));

    await user.click(screen.getByRole('button', { name: 'Reset filters' }));
    expect(await status('Loading…')).toBeInTheDocument();
    answers.shift()?.();
    await status('Showing 1–25 of 60');
    // The next page isn't there yet.
    await user.click(screen.getByRole('button', { name: 'Next page' }));
    expect(screen.getByText('Showing 1–25 of 60')).toBeInTheDocument();
    answers.shift()?.();
    await status('Showing 26–50 of 60');
    answers.shift()?.();
  });

  it('can have another size', async () => {
    addMany(60);
    const { user } = renderApp('/transactions?page=2');
    await status('Showing 51–60 of 60');

    await user.selectOptions(screen.getByLabelText('Transactions per page'), '25 per page');

    await status('Showing 1–25 of 60');
  });

  it('after the last one lead to the last one', async () => {
    addMany(60);
    const { router } = renderApp('/transactions?page=9');

    await status('Showing 51–60 of 60');
    expect(router.state.location.search).toBe('?page=2');
  });
});

it('gets its filters back from the editor, whatever the address looks like', async () => {
  addThree();
  const { user, router } = renderApp('/transactions/?kind=income');
  await showsNotes('Pay');

  await user.click(screen.getByRole('link', { name: /Pay/ }));
  await user.click(await screen.findByRole('link', { name: 'Cancel' }));

  await showsNotes('Pay');
  expect(router.state.location.search).toBe('?kind=income');
});

it('keeps the filters usable when loading fails', async () => {
  addThree();
  const { user } = renderApp('/transactions');
  await status('Showing 1–3 of 3');
  server.use(http.post('*/api/v1/transactions/search', () => problem(429, 'rate-limited')));

  await user.selectOptions(screen.getByLabelText('Type'), 'Income');

  expect(await screen.findByRole('alert')).toHaveTextContent('Too many requests');
  expect(screen.getByLabelText('Type')).toHaveValue('income');
  expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument();
});
