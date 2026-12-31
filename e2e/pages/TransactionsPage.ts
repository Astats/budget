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
  /** Rows of the table on large screens, cards on small ones. */
  readonly rows: Locator;
  readonly search: Locator;

  constructor(private readonly page: Page) {
    this.rows = page
      .getByRole('table', { name: 'Transactions' })
      .getByRole('row')
      .filter({ has: page.getByRole('cell') }) // not the column headers
      .or(page.getByRole('list', { name: 'Transactions' }).getByRole('listitem'));
    this.search = page.getByLabel('Search notes');
  }

  async open(): Promise<void> {
    await this.page.getByRole('link', { name: 'Transactions', exact: true }).click();
    await expect(this.page.getByRole('heading', { level: 1, name: 'Transactions' })).toBeVisible();
  }

  row(text: string): Locator {
    return this.rows.filter({ hasText: text });
  }

  /** These transactions and no others, in this order. */
  async expectRows(...notes: string[]): Promise<void> {
    await expect(this.rows).toHaveCount(notes.length);
    await expect(this.rows).toContainText(notes);
  }

  button(name: string): Locator {
    return this.page.getByRole('button', { name, exact: true });
  }

  async add({ kind, amount, currency, category, date, note }: TransactionInput): Promise<void> {
    await this.page.getByRole('link', { name: 'New transaction' }).click();
    if (kind) await this.page.getByRole('radio', { name: kind }).check();
    // By role: on the way here, the summary of a dashboard chart has the word too.
    await this.page.getByRole('textbox', { name: 'Amount' }).fill(amount);
    if (currency) await this.page.getByLabel('Currency').selectOption(currency);
    await this.page.getByLabel('Category').selectOption({ label: category });
    if (date) await this.page.getByLabel('Date').fill(date);
    if (note) await this.page.getByLabel('Note', { exact: true }).fill(note);
    await this.button('Save').click();
    await expect(this.page.getByText('Transaction saved.')).toBeVisible();
  }
}
