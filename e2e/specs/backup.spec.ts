import path from 'node:path';

import { createTransactions } from '../fixtures/api.ts';
import { expect, test } from '../fixtures/test.ts';
import { BackupCard } from '../pages/BackupCard.ts';
import { TransactionsPage } from '../pages/TransactionsPage.ts';

/** The backup of another account, with a deleted transaction and a deleted category. */
const OTHER_ACCOUNT = path.resolve(import.meta.dirname, '../../test-data/export/v1.json');

test('J12 an exported account is restored: merge and replace @smoke', async ({
  page,
  context,
  sessionPage,
  throwawayUser,
}) => {
  const backup = new BackupCard(page);
  const transactions = new TransactionsPage(page);
  await sessionPage.signIn(throwawayUser);
  await createTransactions(context, [
    { kind: 'income', category: 'Salary', amountMinor: 350_000, date: '2026-04-01', note: 'Pay' },
    { kind: 'expense', category: 'Food', amountMinor: 1250, date: '2026-04-02', note: 'Lunch' },
  ]);
  await backup.open();
  const saved = await backup.download();
  await transactions.open();
  await transactions.expectRows('Lunch', 'Pay');
  await transactions.add({ amount: '5', category: 'Food', date: '2026-04-03', note: 'Later' });

  // A merge keeps what is newer than the backup, and adds nothing that is already there.
  await backup.open();
  await backup.choose(saved, 'merge');
  await backup.submit(
    'Restore',
    'Transactions: 0 added, 0 updated. Categories: 0 added, 0 updated.',
  );
  await transactions.open();
  await transactions.expectRows('Later', 'Lunch', 'Pay');

  await backup.open();
  await backup.choose(OTHER_ACCOUNT, 'merge');
  await backup.submit(
    'Restore',
    'Transactions: 3 added, 0 updated. Categories: 2 added, 0 updated.',
  );
  await transactions.open();
  await transactions.expectRows('Algas un prēmijas 🎉', 'Later', 'Lunch', 'Pay', 'second line');

  // A replace asks for the word first, and offers the data that it deletes.
  await backup.open();
  await backup.choose(saved, 'replace');
  const replace = page.getByRole('button', { name: 'Replace my data' });
  await expect(replace).toHaveAttribute('aria-disabled', 'true');
  const before = await backup.download('Download current data');
  await backup.confirmation.fill('REPLACE');
  await replace.click();
  await expect(
    page.getByText(/^Backup restored\. Transactions: 2 added, 0 updated\./),
  ).toBeFocused();
  await transactions.open();
  await transactions.expectRows('Lunch', 'Pay');

  // ... which is a backup too.
  await backup.open();
  await backup.choose(before, 'replace');
  await backup.confirmation.fill('REPLACE');
  await replace.click();
  await expect(page.getByText(/^Backup restored\./)).toBeFocused();
  await transactions.open();
  await transactions.expectRows('Algas un prēmijas 🎉', 'Later', 'Lunch', 'Pay', 'second line');
});
