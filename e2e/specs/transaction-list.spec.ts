import { randomUUID } from 'node:crypto';

import { createTransactions, type NewTransaction } from '../fixtures/api.ts';
import { serviceLogs } from '../fixtures/logs.ts';
import { expect, test } from '../fixtures/test.ts';
import { createThrowawayUser } from '../fixtures/users.ts';
import { SessionPage } from '../pages/SessionPage.ts';
import { TransactionsPage } from '../pages/TransactionsPage.ts';

// The table, also in the project with a phone. Cards are checked where a test makes the page small.
test.use({ viewport: { width: 1280, height: 800 } });

/** On this device's calendar, as the app sees it. */
function today(): string {
  const now = new Date();
  const pad = (value: number) => String(value).padStart(2, '0');
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

const RENT = { category: 'Housing', amountMinor: 90_000, date: '2024-11-01', note: 'rent' };
const BREAD = { category: 'Food', amountMinor: 250, date: '2024-12-02', note: 'bread' };
const BONUS = { category: 'Gifts', amountMinor: 5000, date: today(), note: 'bonus' };
const PAY = { category: 'Salary', amountMinor: 200_000, date: '2020-06-30', note: 'pay' };
const FOUR: NewTransaction[] = [
  { kind: 'expense', ...RENT },
  { kind: 'expense', ...BREAD },
  { kind: 'income', ...BONUS },
  { kind: 'income', ...PAY },
];

test('J5 each sort direction @smoke', async ({ page, context, sessionPage, throwawayUser }) => {
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await createTransactions(context, FOUR);
  await transactions.open();
  await transactions.expectRows('bonus', 'bread', 'rent', 'pay');

  for (const [column, ...ascending] of [
    ['Date', 'pay', 'rent', 'bread', 'bonus'],
    ['Amount', 'bread', 'bonus', 'rent', 'pay'],
    ['Category', 'bread', 'bonus', 'rent', 'pay'],
    ['Type', 'rent', 'bread', 'bonus', 'pay'],
  ] as const) {
    const header = page.getByRole('columnheader', { name: column });
    await transactions.button(column).click();
    await expect(header).toHaveAttribute('aria-sort', 'ascending');
    await transactions.expectRows(...ascending);
    await transactions.button(column).click();
    await expect(header).toHaveAttribute('aria-sort', 'descending');
    await transactions.expectRows(...ascending.toReversed());
  }

  await page.setViewportSize({ width: 375, height: 812 });
  await page.getByLabel('Sort by').selectOption('Amount, lowest first');
  await transactions.expectRows('bread', 'bonus', 'rent', 'pay');
});

test('J5 each filter, which survives a reload except for the search text @smoke', async ({
  page,
  context,
  sessionPage,
  throwawayUser,
}) => {
  const transactions = new TransactionsPage(page);
  const reset = async () => {
    await transactions.button('Reset filters').click();
    await transactions.expectRows('bonus', 'bread', 'rent', 'pay');
  };
  await sessionPage.signIn(throwawayUser);
  await createTransactions(context, FOUR);
  await transactions.open();

  await page.getByLabel('Type').selectOption('Income');
  await transactions.expectRows('bonus', 'pay');
  await reset();
  await page.getByText('Categories (0 selected)').click();
  await page.getByRole('checkbox', { name: 'Food' }).check();
  await page.getByRole('checkbox', { name: 'Salary' }).check();
  await transactions.expectRows('bread', 'pay');
  await reset();
  await page.getByLabel('Period').selectOption('This year');
  await transactions.expectRows('bonus');
  await reset();
  await page.getByLabel('Period').selectOption('Custom dates');
  await page.getByLabel('From').fill('2024-11-01');
  await transactions.expectRows('bonus', 'bread', 'rent');
  await page.getByLabel('To', { exact: true }).fill('2024-12-01');
  await transactions.expectRows('rent');
  await reset();
  await transactions.search.fill('B');
  await transactions.expectRows('bonus', 'bread');

  await page.getByLabel('Type').selectOption('Expense');
  await page.getByLabel('Period').selectOption('Custom dates');
  await page.getByLabel('From').fill('2024-01-01');
  await transactions.button('Amount').click();
  await transactions.expectRows('bread');
  await page.reload();
  await expect(transactions.search).toHaveValue('');
  await expect(page.getByLabel('Type')).toHaveValue('expense');
  await expect(page.getByLabel('From')).toHaveValue('2024-01-01');
  await transactions.expectRows('bread', 'rent');

  // The editor leads back to the same list.
  await transactions.row('rent').getByRole('link').click();
  await page.getByLabel('Note', { exact: true }).fill('rent paid');
  await transactions.button('Save').click();
  await transactions.expectRows('bread', 'rent paid');
});

test('J5 pagination @smoke', async ({ page, context, sessionPage, throwawayUser }) => {
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await createTransactions(
    context,
    Array.from({ length: 27 }, (_, i) => ({
      kind: 'expense',
      ...BREAD,
      note: `number ${String(i + 1)}.`,
    })),
  );
  await transactions.open();
  await expect(transactions.rows).toHaveCount(27);
  await page.getByLabel('Transactions per page').selectOption('25 per page');
  await expect(transactions.rows).toHaveCount(25);
  await expect(transactions.rows.first()).toContainText('number 27.');

  await transactions.button('Next page').click();
  await transactions.expectRows('number 2.', 'number 1.');
  await page.reload();
  await transactions.expectRows('number 2.', 'number 1.');
  await expect(page.getByText('Showing 26–27 of 27')).toBeVisible();
  await transactions.button('Previous page').click();
  await expect(transactions.rows).toHaveCount(25);
});

test('J8 two users never see each other’s data @smoke @security', async ({
  page,
  context,
  browser,
  sessionPage,
  throwawayUser,
}) => {
  const other = await createThrowawayUser();
  const otherContext = await browser.newContext();
  const otherPage = await otherContext.newPage();
  const mine = new TransactionsPage(page);
  const theirs = new TransactionsPage(otherPage);
  await sessionPage.signIn(throwawayUser);
  await new SessionPage(otherPage).signIn(other.user);
  await createTransactions(context, [{ kind: 'expense', ...RENT }]);
  await createTransactions(otherContext, [{ kind: 'expense', ...BREAD }]);

  await mine.open();
  await mine.expectRows('rent');
  await theirs.open();
  await theirs.expectRows('bread');

  await page.getByText('Categories (0 selected)').click();
  await page.getByRole('checkbox', { name: 'Housing' }).check();
  await mine.expectRows('rent');
  await otherPage.goto(page.url());
  await expect(otherPage.getByText('No transactions match the filters.')).toBeVisible();

  await mine.row('rent').getByRole('link').click();
  await expect(page.getByLabel('Note', { exact: true })).toHaveValue('rent');
  await otherPage.goto(page.url());
  await expect(otherPage.getByRole('alert')).toContainText('This no longer exists.');
  await expect(otherPage.getByLabel('Note', { exact: true })).toHaveCount(0);

  await otherContext.close();
  await other.remove();
});

test('SEC-W04 the search text is in no URL, history entry or server log @security', async ({
  page,
  context,
  sessionPage,
  throwawayUser,
}) => {
  const secret = `secret${randomUUID().slice(0, 8)}`;
  const urls: string[] = [];
  let searches = 0;
  context.on('request', (request) => {
    urls.push(request.url(), request.headers().referer ?? '');
    if (request.postData()?.includes(`"text":"${secret}"`)) searches++;
  });
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await createTransactions(context, [
    { kind: 'expense', ...RENT },
    { kind: 'expense', ...BREAD, note: secret },
  ]);
  await transactions.open();

  await transactions.search.fill(secret);
  await transactions.expectRows(secret);
  await transactions.button('Amount').click();
  await expect(page).toHaveURL(/\?sort=/);
  await transactions.row(secret).getByRole('link').click();
  await expect(page.getByLabel('Note', { exact: true })).toHaveValue(secret);
  await page.goBack();
  await transactions.expectRows(secret, 'rent');
  expect(searches).toBeGreaterThan(0);

  const history = await page.evaluate(() =>
    window.navigation
      .entries()
      .map((entry) => `${entry.url ?? ''} ${JSON.stringify(entry.getState())}`)
      .concat(JSON.stringify(window.history.state), document.title),
  );
  expect(history.length).toBeGreaterThan(2);
  expect([...urls, ...history].join('\n')).not.toContain(secret);

  // Shows that a text in a URL would be found: the log is on, has query strings and is up to date.
  const marker = randomUUID();
  await context.request.get(`/api/v1/info?marker=${marker}`);
  await expect.poll(() => serviceLogs('web')).toContain(marker);
  const edgeLog = serviceLogs('web');
  expect(edgeLog).toContain('/api/v1/transactions/search');
  expect(edgeLog.includes(secret), 'search text in the log of Caddy').toBe(false);
  const appLog = serviceLogs('app');
  expect(appLog).toContain('Started ');
  expect(appLog.includes(secret), 'search text in the log of the app').toBe(false);

  // The same log must not help to take over a session either.
  expect(edgeLog).toContain('"/login/oauth2/code/keycloak"');
  expect(edgeLog).not.toMatch(/code=|state=|XSRF|__Host-SESSION/i);
});
