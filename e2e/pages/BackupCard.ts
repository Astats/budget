import { readFileSync } from 'node:fs';

import type { Locator, Page } from '@playwright/test';

import { expect } from '../fixtures/test.ts';

/** The card "Backup" of the page "Import / Export". */
export class BackupCard {
  readonly confirmation: Locator;

  constructor(private readonly page: Page) {
    this.confirmation = page.getByLabel('Type REPLACE to confirm');
  }

  async open(): Promise<void> {
    await this.page.getByRole('link', { name: 'Import / Export' }).click();
    await expect(this.page.getByRole('heading', { name: 'Backup', exact: true })).toBeVisible();
  }

  /** Presses the button and returns the file that the browser saves. */
  async download(button = 'Download backup') {
    const started = this.page.waitForEvent('download');
    await this.page.getByRole('button', { name: button }).click();
    const file = await started;
    expect(file.suggestedFilename()).toMatch(/^budget-account-\d{4}-\d{2}-\d{2}\.json$/);
    return {
      name: file.suggestedFilename(),
      mimeType: 'application/json',
      buffer: readFileSync(await file.path()),
    };
  }

  async choose(
    file: Parameters<Locator['setInputFiles']>[0],
    mode: 'merge' | 'replace',
  ): Promise<void> {
    await this.page.getByLabel('Backup file').setInputFiles(file);
    const label = mode === 'merge' ? 'Keep it and add the backup' : 'Replace it with the backup';
    await this.page.getByRole('radio', { name: label }).check();
  }

  async submit(button: 'Restore' | 'Replace my data', result: string): Promise<void> {
    await this.page.getByRole('button', { name: button, exact: true }).click();
    await expect(this.page.getByText(`Backup restored. ${result}`, { exact: true })).toBeFocused();
  }
}
