import type { Locator, Page } from '@playwright/test';

export class CategoriesPage {
  readonly expenses: Locator;
  readonly dialog: Locator;

  constructor(private readonly page: Page) {
    this.expenses = page.getByRole('list', { name: 'Expense categories' }).getByRole('listitem');
    this.dialog = page.getByRole('dialog');
  }

  async open(): Promise<void> {
    await this.page.getByRole('link', { name: 'Categories' }).click();
    await this.expenses.first().waitFor();
  }

  button(name: string): Locator {
    return this.page.getByRole('button', { name, exact: true });
  }
}
