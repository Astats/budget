import { expect, type Locator, type Page } from '@playwright/test';

export class DashboardPage {
  readonly period: Locator;
  readonly recent: Locator;
  readonly charts: Locator;

  constructor(private readonly page: Page) {
    this.period = page.getByLabel('Period');
    this.recent = page.getByRole('list', { name: 'Recent transactions' }).getByRole('listitem');
    this.charts = page.getByRole('main').getByRole('img', { name: /^Bar chart/ });
  }

  async open(): Promise<void> {
    await this.page.getByRole('link', { name: 'Dashboard', exact: true }).click();
    await expect(this.page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
  }

  /** Waits for every report. They all start to load together, so none can follow. */
  async waitUntilLoaded(): Promise<void> {
    await expect(this.page.getByRole('region', { name: 'Totals' })).toBeVisible();
    await expect(this.page.getByText('Loading…')).toHaveCount(0);
  }

  /** The amount of a tile, e.g. of "Income · EUR". */
  total(label: string): Locator {
    return this.page.locator('dt', { hasText: label }).locator('+ dd');
  }

  /** A row of the table next to a chart. */
  row(table: string | RegExp, header: string): Locator {
    return this.page
      .getByRole('table', { name: table })
      .getByRole('row')
      .filter({ has: this.page.getByRole('rowheader', { name: header, exact: true }) });
  }
}
