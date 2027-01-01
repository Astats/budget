import path from 'node:path';

import type { Locator, Page } from '@playwright/test';

import { expect } from '../fixtures/test.ts';

/** A file of test-data/csv. */
export const fixture = (name: string) =>
  path.resolve(import.meta.dirname, '../../test-data/csv', `${name}.csv`);

export class ImportPage {
  readonly preview: Locator;
  readonly rows: Locator;

  constructor(readonly page: Page) {
    this.preview = page.getByRole('region', { name: /^Preview of/ });
    this.rows = this.preview.getByRole('table').locator('tbody tr');
  }

  async open(): Promise<void> {
    await this.page.getByRole('link', { name: 'Import / Export' }).click();
    await expect(this.page.getByRole('heading', { name: 'Import from CSV' })).toBeVisible();
  }

  async upload(file: Parameters<Locator['setInputFiles']>[0]): Promise<void> {
    await this.page.getByLabel('CSV file').setInputFiles(file);
    await this.page.getByRole('button', { name: 'Preview' }).click();
  }

  async openPreview(name: string): Promise<void> {
    await this.upload(fixture(name));
    await expect(
      this.preview.getByRole('heading', { name: `Preview of ${name}.csv` }),
    ).toBeFocused();
  }

  /** New rows, duplicates, rows with errors, new categories. */
  async expectCounts(...counts: number[]): Promise<void> {
    await expect(this.preview.locator('dd')).toHaveText(counts.map(String));
  }

  async commit(button: string, result: string): Promise<void> {
    await this.page.getByRole('button', { name: button }).click();
    await expect(this.page.getByText(result, { exact: true })).toBeFocused();
  }
}
