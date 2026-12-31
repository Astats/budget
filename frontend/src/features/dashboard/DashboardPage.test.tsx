import { act, screen, waitFor, within } from '@testing-library/react';
import { http } from 'msw';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { TRANSACTIONS_KEY } from '@/api/query-keys';
import { FakeCategories } from '@/testing/msw/categories';
import { fixtures, problem, settingsResponse } from '@/testing/msw/handlers';
import { FakeReports } from '@/testing/msw/reports';
import { server } from '@/testing/msw/server';
import { FakeTransactions } from '@/testing/msw/transactions';
import { renderApp } from '@/testing/render';

let reports: FakeReports;
let transactions: FakeTransactions;
let categories: FakeCategories;

const MONTHS = Array.from({ length: 12 }, (_, i) => ({
  month: `2026-${String(i + 1).padStart(2, '0')}`,
  income: '0',
  expense: '0',
}));

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date(2026, 11, 15) });
  reports = new FakeReports();
  reports.monthly = MONTHS;
  transactions = new FakeTransactions();
  categories = new FakeCategories({ expense: ['Housing', 'Food'], income: ['Salary'] });
  server.use(...reports.handlers, ...transactions.handlers, ...categories.handlers);
});

afterEach(() => {
  vi.useRealTimers();
  vi.doUnmock('./DashboardCharts');
});

/** What the tile with this label says. */
const tile = async (label: string) => (await screen.findByText(label)).nextElementSibling;
const section = (name: string) =>
  screen.getByRole('heading', { level: 2, name }).closest<HTMLElement>('[data-slot=card]')!;
const cells = (table: HTMLElement) =>
  within(table)
    .getAllByRole('row')
    .slice(1)
    .map((row) => [...row.children].map(({ textContent }) => textContent));

describe('totals', () => {
  it('are shown for each currency, exactly', async () => {
    reports.totals = [
      { currency: 'EUR', income: '123456', expense: '200000', balance: '-76544' },
      { currency: 'JPY', income: '9007199254740993', expense: '0', balance: '9007199254740993' },
    ];
    renderApp();

    expect(await tile('Income · EUR')).toHaveTextContent('€1,234.56');
    expect(await tile('Expenses · EUR')).toHaveTextContent('€2,000.00');
    expect(await tile('Balance · EUR')).toHaveTextContent('-€765.44');
    expect(await tile('Balance · JPY')).toHaveTextContent('¥9,007,199,254,740,993');
  });

  it('are zero in the base currency when there is nothing', async () => {
    server.use(
      http.get('*/api/v1/settings', () =>
        settingsResponse({ ...fixtures.settings, baseCurrency: 'JPY' }, 0),
      ),
    );
    renderApp();

    expect(await tile('Balance · JPY')).toHaveTextContent('¥0');
    expect(await screen.findByText('No expenses in JPY in this period.')).toBeInTheDocument();
    expect(await screen.findByText('No transactions yet.')).toBeInTheDocument();
    // The charts have one currency only, and say which.
    expect(section('Expenses by category · JPY')).toBeInTheDocument();
    expect(section('Income and expenses, last 12 months · JPY')).toBeInTheDocument();
    expect(reports.requests).toContain('monthly?currency=JPY&months=12');
  });
});

describe('period', () => {
  it('is this month at first, and applies to the totals and categories', async () => {
    const { user, router } = renderApp();
    await tile('Income · EUR');
    expect(screen.getByLabelText('Period')).toHaveValue('this-month');
    expect(screen.getByText('Dec 1, 2026 – Dec 31, 2026')).toBeInTheDocument();
    reports.requests.length = 0;

    await user.selectOptions(screen.getByLabelText('Period'), 'This year');

    expect(screen.getByText('Jan 1, 2026 – Dec 31, 2026')).toBeInTheDocument();
    await waitFor(() => {
      expect(reports.requests.sort()).toEqual([
        'by-category?dateFrom=2026-01-01&dateTo=2026-12-31&kind=expense',
        'totals?dateFrom=2026-01-01&dateTo=2026-12-31',
      ]);
    });
    expect(router.state.location.search).toBe('?period=this-year');
    await user.selectOptions(screen.getByLabelText('Period'), 'This month');
    expect(router.state.location.search).toBe('');
  });

  it('comes from the address, unless that makes no sense', async () => {
    const { router } = renderApp('/?period=last-month');
    expect(await screen.findByText('Nov 1, 2026 – Nov 30, 2026')).toBeInTheDocument();

    await act(() => router.navigate('/?period=custom'));

    expect(screen.getByLabelText('Period')).toHaveValue('this-month');
  });

  it('keeps the old totals, marked as busy, until the new ones are there', async () => {
    reports.totals = [{ currency: 'EUR', income: '100', expense: '0', balance: '100' }];
    const { user } = renderApp();
    await tile('Income · EUR');
    let answer: () => void = () => undefined;
    reports.beforeAnswer = (request) =>
      request.startsWith('totals')
        ? new Promise<void>((resolve) => (answer = resolve))
        : Promise.resolve();
    reports.totals = [{ currency: 'EUR', income: '700', expense: '0', balance: '700' }];

    await user.selectOptions(screen.getByLabelText('Period'), 'This year');

    const totals = screen.getByRole('region', { name: 'Totals' });
    expect(totals).toHaveAttribute('aria-busy', 'true');
    expect(await tile('Income · EUR')).toHaveTextContent('€1.00');
    await waitFor(() => {
      expect(reports.requests.at(-1)).toMatch(/2026-01-01/);
    });
    answer();
    await waitFor(async () => {
      expect(await tile('Income · EUR')).toHaveTextContent('€7.00');
    });
    expect(totals).toHaveAttribute('aria-busy', 'false');
  });
});

describe('expenses by category', () => {
  it('are a chart and a table, in the base currency only', async () => {
    reports.byCategory = [
      { categoryId: categories.get('Housing').id, currency: 'EUR', total: '120000' },
      { categoryId: categories.get('Food').id, currency: 'EUR', total: '4550' },
      { categoryId: categories.get('Food').id, currency: 'JPY', total: '999' },
    ];
    renderApp();

    const table = await screen.findByRole('table', { name: 'Expenses by category' });
    expect(cells(table)).toEqual([
      ['Housing', '€1,200.00'],
      ['Food', '€45.50'],
    ]);
    const chart = within(section('Expenses by category · EUR')).getByRole('img');
    expect(chart).toHaveAccessibleName(/The largest is Housing with €1,200\.00/);
    await waitFor(() => {
      expect(chart.querySelectorAll('.recharts-bar-rectangle')).toHaveLength(2);
    });
    // Nothing in the drawing takes the focus: it is one image.
    expect(chart.querySelector('[tabindex="0"]')).toBeNull();
  });

  it('list every category, also those the chart puts together', async () => {
    const names = Array.from({ length: 12 }, (_, i) => `Category ${String(i + 1)}`);
    const many = new FakeCategories({ expense: names, income: [] });
    server.use(...many.handlers);
    reports.byCategory = names.map((name, i) => ({
      categoryId: many.get(name).id,
      currency: 'EUR',
      total: String(100 - i),
    }));
    renderApp();

    const table = await screen.findByRole('table', { name: 'Expenses by category' });
    expect(cells(table)).toHaveLength(12);
    const chart = within(section('Expenses by category · EUR')).getByRole('img');
    await waitFor(() => {
      expect(chart.querySelectorAll('.recharts-bar-rectangle')).toHaveLength(9);
    });
  });
});

describe('last 12 months', () => {
  beforeEach(() => {
    reports.monthly = MONTHS.map((month) =>
      month.month === '2026-12' ? { ...month, income: '350000', expense: '4550' } : month,
    );
  });

  it('are a chart and a table', async () => {
    const { user } = renderApp();

    await user.click(await screen.findByText('Show as table'));
    const rows = cells(screen.getByRole('table', { name: /last 12 months/ }));
    expect(rows).toHaveLength(12);
    expect(rows[0]).toEqual(['Jan 2026', '€0.00', '€0.00']);
    expect(rows[11]).toEqual(['Dec 2026', '€3,500.00', '€45.50']);
    const chart = within(section('Income and expenses, last 12 months · EUR')).getByRole('img');
    expect(chart).toHaveAccessibleName(/€3,500\.00 income and €45\.50 expenses/);
    await waitFor(() => {
      expect(chart.querySelectorAll('.recharts-bar')).toHaveLength(2);
    });
    expect(
      [...chart.querySelectorAll('.recharts-legend-item')].map(({ textContent }) => textContent),
    ).toEqual(['Income', 'Expenses']);
  });

  it('have their table even when the chart can not be loaded', async () => {
    vi.resetModules();
    vi.doMock('./DashboardCharts', () => {
      throw new Error('gone after a release');
    });
    const { MonthlyReport } = await import('./Reports');
    const { render } = await import('@testing-library/react');
    render(<MonthlyReport months={reports.monthly} currency="EUR" />);

    expect(await screen.findByText(/The chart could not be loaded/)).toBeInTheDocument();
    expect(screen.getByRole('table', { hidden: true })).toBeInTheDocument();
  });
});

describe('recent transactions', () => {
  it('are the latest five, and lead to the editor and back to the whole list', async () => {
    for (let day = 1; day <= 6; day++) {
      transactions.add({
        categoryId: categories.get('Food').id,
        note: `Note ${String(day)}`,
        date: `2026-12-0${String(day)}`,
      });
    }
    const { user, router } = renderApp('/?period=last-month');

    const list = await screen.findByRole('list', { name: 'Recent transactions' });
    expect(
      within(list)
        .getAllByText(/^Note/)
        .map(({ textContent }) => textContent),
    ).toEqual(['Note 6', 'Note 5', 'Note 4', 'Note 3', 'Note 2']);
    await user.click(within(list).getByRole('link', { name: /Note 6/ }));
    await user.click(await screen.findByRole('link', { name: 'Cancel' }));

    // Not "last month" as well: that was the period of the dashboard.
    expect(router.state.location).toMatchObject({ pathname: '/transactions', search: '' });
  });
});

it('is up to date after a transaction was deleted', async () => {
  transactions.add({ categoryId: categories.get('Food').id, note: 'Lunch' });
  reports.totals = [{ currency: 'EUR', income: '0', expense: '1250', balance: '-1250' }];
  const { user } = renderApp();
  expect(await tile('Expenses · EUR')).toHaveTextContent('€12.50');
  await user.click(await screen.findByRole('link', { name: /Lunch/ }));
  reports.totals = [];

  await user.click(await screen.findByRole('button', { name: 'Delete' }));
  await user.click(await screen.findByRole('link', { name: 'Dashboard' }));

  await waitFor(async () => {
    expect(await tile('Expenses · EUR')).toHaveTextContent('€0.00');
  });
  expect(await screen.findByText('No transactions yet.')).toBeInTheDocument();
});

it('shows the rest when one report fails, and tries again', async () => {
  server.use(
    http.get('*/api/v1/reports/totals', () => problem(429, 'rate-limited'), { once: true }),
  );
  const { user } = renderApp();

  expect(await screen.findByRole('alert')).toHaveTextContent('Too many requests');
  expect(await screen.findByText('Show as table')).toBeInTheDocument();
  await user.click(screen.getByRole('button', { name: 'Try again' }));

  expect(await tile('Income · EUR')).toHaveTextContent('€0.00');
});

it('shows no outdated totals when refreshing them fails', async () => {
  reports.totals = [{ currency: 'EUR', income: '100', expense: '0', balance: '100' }];
  const { queryClient } = renderApp();
  expect(await tile('Income · EUR')).toHaveTextContent('€1.00');
  server.use(http.get('*/api/v1/reports/totals', () => problem(429, 'rate-limited')));

  await act(() => queryClient.invalidateQueries({ queryKey: TRANSACTIONS_KEY }));

  expect(await screen.findByRole('alert')).toHaveTextContent('Too many requests');
  expect(screen.queryByText('Income · EUR')).toBeNull();
});
