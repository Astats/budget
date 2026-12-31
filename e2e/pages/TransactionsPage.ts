import { expect, type Locator, type Page } from '@playwright/test';

export interface TransactionInput {
  kind?: 'Expense' | 'Income';
  amount: string;
  currency?: string;
  category: string;
  /** YYYY-MM-DD */
  date?: string;
  note?: string;
}

export class TransactionsPage {
  readonly rows: Locator;

  constructor(private readonly page: Page) {
    this.rows = page.getByRole('list', { name: 'Transactions' }).getByRole('listitem');
  }

  async open(): Promise<void> {
    await this.page.getByRole('link', { name: 'Transactions', exact: true }).click();
    await expect(this.page.getByRole('heading', { level: 1, name: 'Transactions' })).toBeVisible();
  }

  row(text: string): Locator {
    return this.rows.filter({ hasText: text });
  }

  button(name: string): Locator {
    return this.page.getByRole('button', { name, exact: true });
  }

  async add({ kind, amount, currency, category, date, note }: TransactionInput): Promise<void> {
    await this.page.getByRole('link', { name: 'New transaction' }).click();
    if (kind) await this.page.getByRole('radio', { name: kind }).check();
    await this.page.getByLabel('Amount').fill(amount);
    if (currency) await this.page.getByLabel('Currency').selectOption(currency);
    await this.page.getByLabel('Category').selectOption({ label: category });
    if (date) await this.page.getByLabel('Date').fill(date);
    if (note) await this.page.getByLabel('Note').fill(note);
    await this.button('Save').click();
    await expect(this.page.getByText('Transaction saved.')).toBeVisible();
  }
}
