import { expectAccessible } from '../fixtures/axe.ts';
import { createTransactions } from '../fixtures/api.ts';
import { expect, test } from '../fixtures/test.ts';
import { BackupCard } from '../pages/BackupCard.ts';
import { DashboardPage } from '../pages/DashboardPage.ts';
import { fixture, ImportPage } from '../pages/ImportPage.ts';
import { TransactionsPage } from '../pages/TransactionsPage.ts';

const SIZES = { desktop: { width: 1280, height: 800 }, phone: { width: 375, height: 812 } };

for (const colorScheme of ['light', 'dark'] as const) {
  test.describe(`${colorScheme} theme`, () => {
    test.use({ colorScheme });

    test('signed-out screens have no axe violations @a11y', async ({ page }) => {
      await page.goto('/?sign-in=failed');
      await expect(page.getByRole('alert')).toBeVisible();
      await expectAccessible(page, 'sign-in screen');
      await page.goto('/signed-out');
      await expectAccessible(page, 'signed-out page');
    });

    test('transaction screens have no axe violations @a11y', async ({
      page,
      sessionPage,
      throwawayUser,
    }) => {
      const transactions = new TransactionsPage(page);
      await sessionPage.signIn(throwawayUser);
      await transactions.open();
      await transactions.add({ kind: 'Income', amount: '5', category: 'Salary' });
      await transactions.add({
        amount: '12.50',
        category: 'Food',
        note: `Lunch ${'with friends '.repeat(20)}`,
      });
      for (const [size, viewport] of Object.entries(SIZES)) {
        await page.setViewportSize(viewport);
        await transactions.open();
        await expect(transactions.rows).toHaveCount(2);
        await page.getByText('Categories (0 selected)').click();
        await page.getByLabel('Period').selectOption('Custom dates');
        await page.getByLabel('From').fill('2026-12-31');
        await page.getByLabel('To', { exact: true }).fill('2026-01-01');
        await expect(page.getByText('This is before the first day.')).toBeVisible();
        await expectAccessible(page, `transactions, ${size}`);
        await transactions.button('Reset filters').click();
        // WCAG 1.4.10: nothing is wider than the screen, however long the note.
        await expect(transactions.row('Lunch').getByText('-€12.50')).toBeInViewport({ ratio: 1 });
        await page.getByRole('link', { name: 'New transaction' }).click();
        // This message appears when the field loses the focus, so while "Save" is being pressed. If
        // it moved the button, the click would be lost.
        await page.getByLabel('Amount').fill('-5');
        await transactions.button('Save').click();
        await expect(page.getByText('Choose a category.')).toBeVisible();
        await expectAccessible(page, `new transaction with errors, ${size}`);
        await transactions.open();
        await transactions.row('Lunch').getByRole('link').click();
        await expect(page.getByLabel('Note', { exact: true })).toHaveValue(/^Lunch/);
        await expectAccessible(page, `edit transaction, ${size}`);
        await transactions.button('Delete').click();
        await expect(transactions.rows).toHaveCount(1);
        await expectAccessible(page, `message with "Undo", ${size}`);
        await transactions.button('Undo').click();
        await expect(transactions.rows).toHaveCount(2);
      }
    });

    test('the preview of an import has no axe violations @a11y', async ({
      page,
      sessionPage,
      throwawayUser,
    }) => {
      const imports = new ImportPage(page);
      await sessionPage.signIn(throwawayUser);
      for (const [size, viewport] of Object.entries(SIZES)) {
        await page.setViewportSize(viewport);
        await imports.open();
        await imports.upload(fixture('missing-columns'));
        await expect(page.getByText(/^The first row must have the columns/)).toBeVisible();
        await expectAccessible(page, `refused file, ${size}`);
        await imports.openPreview('monefy-mixed-invalid-rows');
        await expectAccessible(page, `import with errors, ${size}`);
        await imports.openPreview('xss-payloads'); // has new categories with long names
        await expectAccessible(page, `import with new categories, ${size}`);
        // WCAG 1.4.10: nothing is wider than the screen; the table scrolls by itself.
        const overflow = await page.evaluate(
          () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
        );
        expect(overflow).toBeLessThanOrEqual(0);
      }
    });

    test('the dashboard with data has no axe violations @a11y', async ({
      page,
      context,
      sessionPage,
      throwawayUser,
    }) => {
      const dashboard = new DashboardPage(page);
      await sessionPage.signIn(throwawayUser);
      const month = new Date().toISOString().slice(0, 7);
      await createTransactions(context, [
        { kind: 'income', category: 'Salary', amountMinor: 350_000, date: `${month}-01`, note: '' },
        {
          kind: 'expense',
          category: 'Housing',
          amountMinor: 380_000,
          date: `${month}-01`,
          note: '',
        },
        {
          kind: 'expense',
          category: 'Food',
          amountMinor: 4550,
          date: `${month}-02`,
          note: `Groceries ${'and more '.repeat(20)}`,
        },
      ]);
      for (const [size, viewport] of Object.entries(SIZES)) {
        await page.setViewportSize(viewport);
        await page.goto('/?period=last-12-months');
        await expect(dashboard.total('Balance · EUR')).toHaveText('-€345.50');
        await expect(dashboard.charts).toHaveCount(2);
        // Bars, not only the space for them: the drawings are loaded after the page.
        await expect(dashboard.charts.first().locator('.recharts-bar-rectangle path')).toHaveCount(
          2,
        );
        await expect(dashboard.charts.last().locator('.recharts-bar')).toHaveCount(2);
        await page.getByText('Show as table').click();
        await expect(page.getByRole('table', { name: /last 12 months/ })).toBeVisible();
        await expectAccessible(page, `dashboard with data, ${size}`);
        // WCAG 1.4.10: nothing is wider than the screen.
        const overflow = await page.evaluate(
          () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
        );
        expect(overflow).toBeLessThanOrEqual(0);
      }
    });

    for (const [size, viewport] of Object.entries(SIZES)) {
      test(`app screens have no axe violations, ${size} @a11y`, async ({
        page,
        context,
        aliceState,
      }) => {
        await context.addCookies(aliceState.cookies);
        await page.setViewportSize(viewport);
        await page.goto('/');
        await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
        await expectAccessible(page, 'dashboard');
        await page.getByRole('link', { name: 'Categories' }).click();
        await page.getByText('Deleted categories').click();
        await expect(page.getByRole('button', { name: 'Edit Food' })).toBeVisible();
        await expectAccessible(page, 'categories');
        await page.getByRole('button', { name: 'Edit Food' }).click();
        await expect(page.getByRole('button', { name: 'Save' })).toBeEnabled();
        await expectAccessible(page, 'edit category');
        await page.keyboard.press('Escape');
        await page.getByRole('button', { name: 'Delete Food' }).click();
        await expect(page.getByRole('button', { name: 'Delete', exact: true })).toBeEnabled();
        await expectAccessible(page, 'delete category');
        await page.keyboard.press('Escape');
        await page.getByRole('link', { name: 'Import / Export' }).click();
        await expect(page.getByRole('button', { name: 'Export all' })).toBeVisible();
        await expectAccessible(page, 'import and export');
        await new BackupCard(page).choose(
          { name: 'backup.json', mimeType: 'application/json', buffer: Buffer.from('{}') },
          'replace',
        );
        await expect(page.getByLabel('Type REPLACE to confirm')).toBeVisible();
        await expectAccessible(page, 'replace the data with a backup');
        await page.getByRole('link', { name: 'Settings' }).click();
        await expect(page.getByLabel('Base currency')).toBeVisible();
        await expectAccessible(page, 'settings');
        await page.goto('/no-such-page');
        await expect(page.getByRole('heading', { name: 'Page not found' })).toBeVisible();
        await expectAccessible(page, 'not found');
      });
    }
  });
}

test('the navigation works with the keyboard alone @a11y', async ({
  page,
  context,
  aliceState,
}) => {
  await context.addCookies(aliceState.cookies);
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();

  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Skip to main content' })).toBeFocused();
  for (let i = 0; i < 5; i++) await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Settings' })).toBeFocused();
  await page.keyboard.press('Enter');

  await expect(page.getByRole('heading', { level: 1, name: 'Settings' })).toBeVisible();
});
