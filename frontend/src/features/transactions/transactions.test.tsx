import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { delay, http } from 'msw';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { toIsoDate } from '@/lib/dates';
import { FakeCategories } from '@/testing/msw/categories';
import { fixtures, problem, settingsResponse } from '@/testing/msw/handlers';
import { server } from '@/testing/msw/server';
import { FakeTransactions } from '@/testing/msw/transactions';
import { renderApp } from '@/testing/render';

const button = (name: string) => screen.getByRole('button', { name });
const amount = () => screen.findByLabelText('Amount');
const rows = async () => {
  const list = await screen.findByRole('list', { name: 'Transactions' });
  return within(list).getAllByRole('listitem');
};

function setUp() {
  const categories = new FakeCategories({
    expense: ['Housing', 'Food'],
    income: ['Salary', 'Gifts'],
  });
  const api = new FakeTransactions();
  server.use(...categories.handlers, ...api.handlers);
  return { api, categories, food: categories.get('Food').id, salary: categories.get('Salary').id };
}

type User = ReturnType<typeof renderApp>['user'];

async function fillIn(user: User, { text = '12.50', category = 'Food', note = 'Lunch' } = {}) {
  await user.type(await amount(), text);
  await user.selectOptions(screen.getByLabelText('Category'), category);
  if (note) await user.type(screen.getByLabelText('Note'), note);
}

afterEach(() => {
  vi.useRealTimers();
});

describe('transaction list', () => {
  it('shows amounts with their sign and currency, in the order of the server', async () => {
    const { api, food, salary } = setUp();
    api.add({ categoryId: food, note: 'Lunch', amountMinor: 123456 });
    api.add({ categoryId: salary, kind: 'income', currency: 'JPY', amountMinor: 5000 });
    renderApp('/transactions');

    const [first, second] = await rows();
    expect(first).toHaveTextContent(/Salary\+¥5,000Dec 30, 2026/);
    expect(second).toHaveTextContent(/FoodLunch-€1,234.56Dec 30, 2026/);
  });

  it('says so when there are none', async () => {
    setUp();
    renderApp('/transactions');

    expect(await screen.findByText('No transactions yet.')).toBeInTheDocument();
  });

  it('shows notes and category names with HTML as text', async () => {
    const payload = '<img src=x onerror=alert(1)>';
    const { api, categories, food } = setUp();
    categories.changeElsewhere('Food', { name: payload });
    api.add({ categoryId: food, note: `${payload}$t(app.name)` });
    const { container } = renderApp('/transactions');

    expect((await rows())[0]).toHaveTextContent(`${payload}${payload}$t(app.name)`);
    expect(container.querySelector('img')).toBeNull();
  });
});

describe('filtered list', () => {
  const FILTERED = '/transactions?kind=expense&sort=amount%2Casc';

  it.each(['Save', 'Delete', 'Cancel'])('is shown again after "%s"', async (action) => {
    const { api, food } = setUp();
    api.add({ categoryId: food, note: 'Lunch' });
    const { user, router } = renderApp(FILTERED);
    await user.click(within((await rows())[0]!).getByRole('link'));
    await amount();
    await user.click(screen.getByRole(action === 'Cancel' ? 'link' : 'button', { name: action }));

    await screen.findByRole('heading', { name: 'Transactions' });
    const { pathname, search } = router.state.location;
    expect(pathname + search).toBe(FILTERED);
  });
});

describe('new transaction', () => {
  it('starts as an expense of today in the base currency', async () => {
    setUp();
    server.use(
      http.get('*/api/v1/settings', () =>
        settingsResponse({ ...fixtures.settings, baseCurrency: 'JPY' }, 0),
      ),
    );
    renderApp('/transactions/new');

    expect(await amount()).toHaveValue('');
    expect(screen.getByRole('radio', { name: 'Expense' })).toBeChecked();
    expect(screen.getByLabelText('Currency')).toHaveValue('JPY');
    expect(screen.getByLabelText('Date')).toHaveValue(toIsoDate(new Date()));
  });

  it('is stored in minor units and appears in the list', async () => {
    const { api, food } = setUp();
    const { user } = renderApp('/transactions/new');
    await fillIn(user, { text: '1,234.56', note: ' Lunch ' });
    fireEvent.change(screen.getByLabelText('Date'), { target: { value: '2026-02-28' } });
    await user.click(button('Save'));

    expect(await screen.findByText('Transaction saved.')).toBeInTheDocument();
    expect((await rows())[0]).toHaveTextContent('FoodLunch-€1,234.56Feb 28, 2026');
    expect(api.items[0]).toMatchObject({
      kind: 'expense',
      amountMinor: 123456,
      currency: 'EUR',
      categoryId: food,
      date: '2026-02-28',
      note: 'Lunch',
    });
  });

  it('reads the amount in the locale of the settings, also if the page loaded with another one', async () => {
    const { api } = setUp();
    server.use(
      http.get('*/api/v1/settings', () =>
        settingsResponse({ ...fixtures.settings, locale: 'de-DE' }, 0),
      ),
    );
    const { user } = renderApp('/transactions/new');
    await fillIn(user, { text: '1.234' });
    await user.click(button('Save'));

    await waitFor(() => {
      expect(api.items[0]?.amountMinor).toBe(123400);
    });
  });

  it('offers only categories of the chosen kind', async () => {
    const { api, salary } = setUp();
    const { user } = renderApp('/transactions/new');
    await fillIn(user);
    const options = () =>
      within(screen.getByLabelText('Category'))
        .getAllByRole('option')
        .map(({ textContent }) => textContent);
    expect(options()).toEqual(['Choose a category', 'Housing', 'Food']);

    await user.click(screen.getByRole('radio', { name: 'Income' }));

    expect(options()).toEqual(['Choose a category', 'Salary', 'Gifts']);
    expect(screen.getByLabelText('Category')).toHaveValue('');
    await user.click(button('Save'));
    expect(await screen.findByText('Choose a category.')).toBeInTheDocument();
    expect(api.requests).toEqual([]);

    await user.selectOptions(screen.getByLabelText('Category'), 'Salary');
    await user.click(button('Save'));
    await waitFor(() => {
      expect(api.items[0]).toMatchObject({ kind: 'income', categoryId: salary });
    });
  });

  it('shows everything that is missing and moves the focus to the first field', async () => {
    const { api } = setUp();
    const { user } = renderApp('/transactions/new');
    await amount();
    fireEvent.change(screen.getByLabelText('Date'), { target: { value: '' } });
    await user.click(button('Save'));

    expect(await screen.findByText('Enter an amount.')).toBeInTheDocument();
    expect(screen.getByText('Choose a category.')).toBeInTheDocument();
    expect(screen.getByText('Enter a valid date.')).toBeInTheDocument();
    expect(await amount()).toHaveFocus();
    expect(await amount()).toHaveAccessibleDescription('For example 1,234.56 Enter an amount.');
    expect(api.requests).toEqual([]);
  });

  it('moves the focus at once, and never while the user is typing', async () => {
    server.use(...new FakeCategories().handlers);
    const { user } = renderApp('/transactions/new');
    const field = await amount();
    // Someone fast: corrects the first error in the moment it appears. The category is still missing.
    const focusedThen = new Promise((resolve) => {
      new MutationObserver((_, observer) => {
        if (!screen.queryByText('Enter an amount.')) return;
        observer.disconnect();
        resolve(document.activeElement);
        fireEvent.change(field, { target: { value: '42' } });
      }).observe(document.body, { childList: true, subtree: true, characterData: true });
    });

    await user.click(button('Save'));

    expect(await focusedThen).toBe(field);
    await waitFor(() => {
      expect(screen.queryByText('Enter an amount.')).toBeNull();
    });
    await act(() => delay(20));
    expect(screen.getByText('Choose a category.')).toBeInTheDocument();
    expect(field).toHaveFocus();
  });

  it('checks the amount again when the currency changes', async () => {
    setUp();
    const { user } = renderApp('/transactions/new');
    await user.selectOptions(await screen.findByLabelText('Currency'), 'JPY');
    await user.type(await amount(), '12.50');
    await user.tab();
    expect(await screen.findByText('This currency has fewer decimals.')).toBeInTheDocument();

    await user.selectOptions(screen.getByLabelText('Currency'), 'EUR');

    await waitFor(() => {
      expect(screen.queryByText('This currency has fewer decimals.')).not.toBeInTheDocument();
    });
  });

  it('shows errors of the server at the fields', async () => {
    const { api } = setUp();
    api.nextFailure = problem(400, 'validation-failed', [
      { field: 'note', code: 'invalid-format' },
      { field: 'amountMinor', code: 'too-large' },
      { field: 'date', code: 'some-new-code' },
    ]);
    const { user } = renderApp('/transactions/new');
    await fillIn(user);
    await user.click(button('Save'));

    expect(await screen.findByRole('alert')).toHaveTextContent('Some values are not valid.');
    expect(await amount()).toHaveAccessibleDescription(/The value is too large\.$/);
    expect(await amount()).toHaveFocus();
    expect(screen.getByLabelText('Note')).toHaveAccessibleDescription(/The format is not valid\.$/);
    expect(screen.getByLabelText('Date')).toHaveAccessibleDescription('This value is not valid.');

    await user.type(screen.getByLabelText('Note'), '!');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await waitFor(() => {
      expect(screen.getByLabelText('Note')).toBeValid();
    });
    await user.click(button('Save'));
    expect(await screen.findByText('Transaction saved.')).toBeInTheDocument();
  });

  it.each([
    ['too-many-transactions', 'You have reached the limit of 1,000,000 transactions.'],
    ['some-new-code', 'Something went wrong. Please try again.'],
  ])('explains the error %s', async (code, text) => {
    const { api } = setUp();
    api.nextFailure = problem(422, code);
    const { user } = renderApp('/transactions/new');
    await fillIn(user);
    await user.click(button('Save'));

    expect(await screen.findByRole('alert')).toHaveTextContent(text);
  });

  it('stops offering a category that was deleted elsewhere', async () => {
    const { api, categories } = setUp();
    const { user } = renderApp('/transactions/new');
    await fillIn(user);
    categories.changeElsewhere('Food', { deletedAt: '2026-12-30T00:00:00Z' });
    api.nextFailure = problem(404, 'category-not-found');
    await user.click(button('Save'));

    expect(await screen.findByRole('alert')).toHaveTextContent('This category no longer exists.');
    expect(screen.queryByRole('option', { name: 'Food' })).not.toBeInTheDocument();
    expect(screen.getByLabelText('Category')).toHaveValue('');
  });
});

describe('idempotency key', () => {
  it('is repeated when the answer was lost, so nothing is stored twice', async () => {
    const { api } = setUp();
    api.loseAnswers = true;
    const { user } = renderApp('/transactions/new');
    await fillIn(user);
    await user.click(button('Save'));
    await screen.findByRole('alert');
    api.loseAnswers = false;
    await user.click(button('Save'));

    expect(await screen.findByText('Transaction saved.')).toBeInTheDocument();
    expect(api.keys).toHaveLength(2);
    expect(api.keys[0]).toMatch(/^[\da-f-]{36}$/);
    expect(api.keys[1]).toBe(api.keys[0]);
    expect(await rows()).toHaveLength(1);
  });

  it('is another one for other content, and the first again for the first content', async () => {
    const { api } = setUp();
    const { user } = renderApp('/transactions/new');
    const save = async () => {
      api.nextFailure = problem(503, 'service-unavailable');
      await user.click(button('Save'));
      await screen.findByRole('alert');
    };
    await fillIn(user, { note: 'a' });
    await save();
    await user.type(screen.getByLabelText('Note'), 'b');
    await save();
    await user.type(screen.getByLabelText('Note'), '{Backspace}');
    await save();

    const [first, second, third] = api.keys;
    expect(second).not.toBe(first);
    expect(third).toBe(first);
  });

  it('is new for each transaction, also with the same content', async () => {
    const { api } = setUp();
    const { user } = renderApp('/transactions/new');
    await fillIn(user);
    await user.click(button('Save'));
    await user.click(await screen.findByRole('link', { name: 'New transaction' }));
    await fillIn(user);
    await user.click(button('Save'));

    await waitFor(() => {
      expect(api.items).toHaveLength(2);
    });
    expect(api.keys[1]).not.toBe(api.keys[0]);
  });

  it('is not needed for impatient users: a second click while saving sends nothing', async () => {
    const { api } = setUp();
    server.use(
      http.post('*/api/v1/transactions', async () => {
        await delay(50);
      }),
    );
    const { user } = renderApp('/transactions/new');
    await fillIn(user);
    await user.dblClick(button('Save'));
    await user.type(screen.getByLabelText('Note'), '!'); // must not lose track of the request

    expect(await screen.findByText('Transaction saved.')).toBeInTheDocument();
    expect(api.keys).toHaveLength(1);
  });
});

describe('existing transaction', () => {
  async function openLunch(changes = {}) {
    const all = setUp();
    const lunch = all.api.add({ categoryId: all.food, note: 'Lunch', ...changes });
    const app = renderApp('/transactions');
    await app.user.click(await screen.findByRole('link', { name: /Lunch/ }));
    await amount();
    return { ...all, ...app, lunch };
  }

  it('is changed with the version that is shown', async () => {
    const { user, lunch } = await openLunch({ amountMinor: 123456, currency: 'CLF' });
    expect(await amount()).toHaveValue('12.3456');
    expect(screen.getByLabelText('Currency')).toHaveValue('CLF');
    expect(screen.getByLabelText('Category')).toHaveDisplayValue('Food');

    await user.selectOptions(screen.getByLabelText('Currency'), 'EUR');
    await user.clear(await amount());
    await user.type(await amount(), '9.99');
    await user.clear(screen.getByLabelText('Note'));
    await user.click(button('Save'));

    expect(await screen.findByText('Transaction saved.')).toBeInTheDocument();
    await waitFor(async () => {
      expect((await rows())[0]).toHaveTextContent('Food-€9.99Dec 30, 2026');
    });
    expect(lunch).toMatchObject({ amountMinor: 999, currency: 'EUR', note: '', version: 1 });
  });

  it('is not overwritten when it was changed elsewhere', async () => {
    const { api, user, lunch } = await openLunch();
    api.changeElsewhere(lunch, { note: 'Dinner' });
    await user.type(screen.getByLabelText('Note'), ' for two');
    await user.click(button('Save'));

    expect(await screen.findByRole('alert')).toHaveTextContent('This was changed elsewhere.');
    expect(lunch).toMatchObject({ note: 'Dinner', amountMinor: 1250 });
    await user.click(button('Reload'));

    await waitFor(() => {
      expect(screen.getByLabelText('Note')).toHaveValue('Dinner');
    });
    expect(await amount()).toHaveValue('12.50');
    await user.type(screen.getByLabelText('Note'), '!');
    await user.click(button('Save'));
    expect(await screen.findByText('Transaction saved.')).toBeInTheDocument();
    expect(lunch.note).toBe('Dinner!');
  });

  it('keeps the version of the form when newer data arrives in the background', async () => {
    const { api, user, lunch, queryClient } = await openLunch();
    api.changeElsewhere(lunch, { note: 'Dinner' });
    await act(() => queryClient.refetchQueries({ queryKey: ['transaction', lunch.id] }));
    await user.click(button('Save'));

    expect(await screen.findByRole('alert')).toHaveTextContent('This was changed elsewhere.');
    expect(lunch.note).toBe('Dinner');
  });

  it('says so when it was deleted elsewhere', async () => {
    const { user, lunch } = await openLunch();
    lunch.deleted = true;
    await user.click(button('Save'));

    expect(await screen.findByRole('alert')).toHaveTextContent('This no longer exists.');
  });

  it('says so when it does not exist', async () => {
    setUp();
    renderApp('/transactions/0197f000-0000-7000-9000-000000000099');

    expect(await screen.findByRole('alert')).toHaveTextContent('This no longer exists.');
  });

  it('is deleted and comes back with "Undo"', async () => {
    const { api, user } = await openLunch();
    await user.click(button('Delete'));

    expect(await screen.findByText('No transactions yet.')).toBeInTheDocument();
    expect(screen.getByText('Transaction deleted.').parentElement).toHaveFocus();
    await user.click(button('Undo'));

    expect(await screen.findByText('Transaction restored.')).toBeInTheDocument();
    expect(await rows()).toHaveLength(1);
    expect(api.requests).toEqual(['DELETE Lunch', 'POST restore Lunch']);
    expect(screen.queryByRole('button', { name: 'Undo' })).not.toBeInTheDocument();
  });

  it('can be restored later when "Undo" failed', async () => {
    const { api, user } = await openLunch();
    await user.click(button('Delete'));
    await screen.findByText('Transaction deleted.');
    api.nextFailure = problem(409, 'category-deleted');
    await user.click(button('Undo'));
    expect(await screen.findByText(/Restore the category first/)).toBeInTheDocument();

    await user.click(button('Undo'));

    expect(await screen.findByText('Transaction restored.')).toBeInTheDocument();
  });

  it('is not deleted when it was changed elsewhere', async () => {
    const { api, user, lunch } = await openLunch();
    api.changeElsewhere(lunch, { note: 'Dinner' });
    await user.click(button('Delete'));

    expect(await screen.findByRole('alert')).toHaveTextContent('This was changed elsewhere.');
    expect(button('Reload')).toBeInTheDocument();
    expect(lunch.deleted).toBe(false);
  });

  it('has its new category after the old one was deleted and its transactions moved', async () => {
    const { api, categories, food, lunch, user } = await openLunch();
    await user.click(screen.getByRole('link', { name: 'Transactions' }));
    await rows();
    categories.get('Food').transactions = 1;
    server.use(
      http.post(`*/api/v1/categories/${food}/reassign`, () => {
        api.changeElsewhere(lunch, { categoryId: categories.get('Housing').id });
      }),
    );
    await user.click(screen.getByRole('link', { name: 'Categories' }));
    await user.click(await screen.findByRole('button', { name: 'Delete Food' }));
    await waitFor(() => {
      expect(button('Delete')).toBeEnabled();
    });
    await user.click(button('Delete'));
    await user.click(await screen.findByRole('button', { name: 'Move transactions and delete' }));
    await screen.findByText(/1 transaction moved to “Housing”/);
    await user.click(screen.getByRole('link', { name: 'Transactions' }));

    await waitFor(async () => {
      expect((await rows())[0]).toHaveTextContent(/^Housing/);
    });
  });
});

describe('messages', () => {
  async function saveOne() {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const all = setUp();
    const { user } = renderApp('/transactions/new', { fakeTimers: true });
    await fillIn(user);
    await user.click(button('Save'));
    await screen.findByText('Transaction saved.');
    return { ...all, user };
  }
  const wait = (ms: number) =>
    act(async () => {
      await vi.advanceTimersByTimeAsync(ms);
    });

  it('disappear, and give the focus to the page', async () => {
    await saveOne();
    await wait(7000);

    expect(screen.queryByText('Transaction saved.')).not.toBeInTheDocument();
    expect(screen.getByRole('main')).toHaveFocus();
  });

  it('stay while there is something to undo, until they are closed', async () => {
    const { user } = await saveOne();
    await user.click(await screen.findByRole('link', { name: /Lunch/ }));
    await user.click(await screen.findByRole('button', { name: 'Delete' }));
    await screen.findByText('Transaction deleted.');
    await wait(10 * 60_000);
    expect(screen.getByText('Transaction deleted.')).toBeInTheDocument();

    await user.click(button('Close'));

    expect(screen.queryByText('Transaction deleted.')).not.toBeInTheDocument();
  });
});
