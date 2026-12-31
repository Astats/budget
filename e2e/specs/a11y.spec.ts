import AxeBuilder from '@axe-core/playwright';
import type { Page } from '@playwright/test';

import { expect, test } from '../fixtures/test.ts';

async function expectAccessible(page: Page, screen: string) {
  const { violations } = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  const found = violations.map(
    ({ id, impact, nodes }) =>
      `${id} (${impact ?? '?'}): ${nodes.map((node) => node.target.join(' ')).join(', ')}`,
  );
  expect.soft(found, screen).toEqual([]);
}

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
