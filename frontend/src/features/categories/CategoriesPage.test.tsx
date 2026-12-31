import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { delay, http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';

import { FakeCategories } from '@/testing/msw/categories';
import { problem } from '@/testing/msw/handlers';
import { server } from '@/testing/msw/server';
import { renderApp } from '@/testing/render';

const URL = '*/api/v1/categories';
const button = (name: string) => screen.getByRole('button', { name });
const names = (list = 'Expense categories') =>
  within(screen.getByRole('list', { name: list }))
    .getAllByRole('listitem')
    .map((item) => item.textContent);

async function renderCategories(api = new FakeCategories()) {
  server.use(...api.handlers);
  const app = renderApp('/categories');
  await screen.findByRole('list', { name: 'Expense categories' });
  return { ...app, api };
}

/** Clicks a button of the open dialog once it is enabled, i.e. once the version has arrived. */
async function submit(user: ReturnType<typeof renderApp>['user'], name: string) {
  await waitFor(() => {
    expect(button(name)).toBeEnabled();
  });
  await user.click(button(name));
}

describe('category list', () => {
  it('shows the categories by kind, in the order of the server', async () => {
    await renderCategories(
      new FakeCategories({ expense: ['Housing', 'Food'], income: ['Salary', 'Gifts'] }),
    );

    expect(names()).toEqual(['Housing', 'Food']);
    expect(names('Income categories')).toEqual(['Salary', 'Gifts']);
  });

  it('says so when a kind has none', async () => {
    await renderCategories();

    expect(screen.getByText('No categories yet.')).toBeInTheDocument();
  });

  it('shows a name with HTML as text', async () => {
    const payload = '<img src=x onerror=alert(1)>';
    const { container } = await renderCategories(
      new FakeCategories({ expense: [payload], income: [] }),
    );

    expect(names()).toEqual([payload]);
    expect(container.querySelector('img')).toBeNull();
  });

  it('offers to try again when loading fails', async () => {
    const api = new FakeCategories();
    server.use(http.get(URL, () => problem(500, 'internal-error'), { once: true }));
    server.use(...api.handlers.slice(1));
    const { user } = renderApp('/categories');

    const retry = await screen.findByRole('button', { name: 'Try again' });
    server.use(...api.handlers);
    await user.click(retry);

    expect(await screen.findByText('Housing')).toBeInTheDocument();
  });
});

describe('create a category', () => {
  it('sends the trimmed name, the color, the icon and the kind of the list', async () => {
    const { user, api } = await renderCategories();

    await user.click(button('New income category'));
    expect(screen.getByRole('dialog', { name: 'New income category' })).toBeInTheDocument();
    expect(screen.getByLabelText('Name')).toHaveFocus();
    await user.type(screen.getByLabelText('Name'), '  Bonus ');
    fireEvent.change(screen.getByLabelText('Color'), { target: { value: '#123abc' } });
    await user.click(screen.getByRole('radio', { name: 'Gift' }));
    await user.click(button('Create category'));

    expect(await screen.findByText('Category “Bonus” created.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(names('Income categories')).toEqual(['Bonus']);
    expect(api.requests).toEqual([
      'POST {"kind":"income","name":"Bonus","color":"#123abc","icon":"gift"}',
    ]);
  });

  it('asks for a name before it calls the server', async () => {
    const { user, api } = await renderCategories();
    await user.click(button('New expense category'));

    await user.type(screen.getByLabelText('Name'), '   {Enter}');

    expect(screen.getByLabelText('Name')).toHaveAccessibleDescription('This field is required.');
    expect(api.requests).toEqual([]);
  });

  it('keeps the input when the name is taken', async () => {
    const { user } = await renderCategories();
    await user.click(button('New expense category'));

    await user.type(screen.getByLabelText('Name'), 'food{Enter}');

    expect(await screen.findByRole('alert')).toHaveTextContent('already has this name');
    expect(screen.getByLabelText('Name')).toHaveValue('food');
    await user.type(screen.getByLabelText('Name'), 's');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('shows a field error of the server at its field', async () => {
    const { user } = await renderCategories();
    server.use(
      http.post(URL, () =>
        problem(400, 'validation-failed', [{ field: 'name', code: 'invalid-format' }]),
      ),
    );
    await user.click(button('New expense category'));

    await user.type(screen.getByLabelText('Name'), 'Pets{Enter}');

    await waitFor(() => {
      expect(screen.getByLabelText('Name')).toHaveAccessibleDescription('The format is not valid.');
    });
  });

  it('closes with Escape or Cancel without a change', async () => {
    const { user, api } = await renderCategories();

    await user.click(button('New expense category'));
    fireEvent(screen.getByRole('dialog'), new Event('cancel', { cancelable: true }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await user.click(button('New expense category'));
    await user.click(button('Cancel'));

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(api.requests).toEqual([]);
  });
});

describe('edit a category', () => {
  it('changes it', async () => {
    const { user, api } = await renderCategories();

    await user.click(button('Edit Food'));
    await user.clear(screen.getByLabelText('Name'));
    await user.type(screen.getByLabelText('Name'), 'Groceries');
    await submit(user, 'Save');

    expect(await screen.findByText('Category “Groceries” saved.')).toBeInTheDocument();
    expect(names()).toEqual(['Housing', 'Groceries', 'Other']);
    expect(api.get('Groceries')).toMatchObject({ color: '#ea580c', icon: 'tag', version: 1 });
  });

  it('does not overwrite a change made elsewhere', async () => {
    const { user, api } = await renderCategories();
    await user.click(button('Edit Food'));
    await waitFor(() => {
      expect(button('Save')).toBeEnabled();
    });
    api.changeElsewhere('Food', { name: 'Meals' });

    await user.type(screen.getByLabelText('Name'), 's{Enter}');
    expect(await screen.findByRole('alert')).toHaveTextContent('changed elsewhere');
    expect(screen.getByLabelText('Name')).toHaveValue('Foods');
    await user.click(button('Reload'));

    await waitFor(() => {
      expect(screen.getByLabelText('Name')).toHaveValue('Meals');
    });
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await user.type(screen.getByLabelText('Name'), '!{Enter}');
    expect(await screen.findByText('Category “Meals!” saved.')).toBeInTheDocument();
  });

  it('explains that the category was deleted elsewhere', async () => {
    const { user, api } = await renderCategories();
    api.changeElsewhere('Food', { deletedAt: '2026-12-31T00:00:00Z' });

    await user.click(button('Edit Food'));

    expect(await screen.findByRole('alert')).toHaveTextContent('no longer exists');
    expect(button('Save')).toBeDisabled();
  });
});

describe('delete a category', () => {
  it('deletes an unused one and can restore it', async () => {
    const { user, api } = await renderCategories();

    await user.click(button('Delete Food'));
    await submit(user, 'Delete');
    expect(await screen.findByText('Category “Food” deleted.')).toBeInTheDocument();
    expect(names()).toEqual(['Housing', 'Other']);

    await user.click(screen.getByText('Deleted categories'));
    await user.click(await screen.findByRole('button', { name: 'Restore Food' }));

    expect(await screen.findByText('Category “Food” restored.')).toBeInTheDocument();
    expect(names()).toContain('Food');
    expect(screen.getByText('There are no deleted categories.')).toBeInTheDocument();
    expect(api.requests).toEqual(['DELETE Food', 'POST restore Food']);
  });

  it('moves the transactions of a used one to the chosen category first', async () => {
    const api = new FakeCategories();
    api.get('Food').transactions = 2;
    const { user } = await renderCategories(api);

    await user.click(button('Delete Food'));
    await submit(user, 'Delete');
    expect(await screen.findByText(/still has transactions/)).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    const target = screen.getByLabelText('Move transactions to');
    expect(within(target).getAllByRole('option')).toHaveLength(2);
    await user.selectOptions(target, 'Other');
    await submit(user, 'Move transactions and delete');

    expect(
      await screen.findByText('Category “Food” deleted. 2 transactions moved to “Other”.'),
    ).toBeInTheDocument();
    expect(api.get('Other').transactions).toBe(2);
    expect(api.requests).toEqual(['DELETE Food', 'POST reassign Food "Other"', 'DELETE Food']);
  });

  it('needs another category of the same kind to move them to', async () => {
    const api = new FakeCategories({ expense: ['Food'], income: ['Salary'] });
    api.get('Food').transactions = 1;
    const { user } = await renderCategories(api);

    await user.click(button('Delete Food'));
    await submit(user, 'Delete');

    expect(await screen.findByText(/Create another category of the same type/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /delete$/i })).not.toBeInTheDocument();
  });

  it('shows what was changed elsewhere before it deletes', async () => {
    const { user, api } = await renderCategories();
    await user.click(button('Delete Food'));
    await waitFor(() => {
      expect(button('Delete')).toBeEnabled();
    });
    api.changeElsewhere('Food', { name: 'Meals' });

    await user.click(button('Delete'));
    await user.click(await screen.findByRole('button', { name: 'Reload' }));

    expect(await screen.findByRole('dialog', { name: 'Delete “Meals”?' })).toBeInTheDocument();
    await submit(user, 'Delete');
    expect(await screen.findByText('Category “Meals” deleted.')).toBeInTheDocument();
  });

  it('explains why a category cannot be restored', async () => {
    const api = new FakeCategories({ expense: ['Food', 'food'], income: [] });
    api.get('Food').deletedAt = '2026-12-31T00:00:00Z';
    const { user } = await renderCategories(api);

    await user.click(screen.getByText('Deleted categories'));
    await user.click(await screen.findByRole('button', { name: 'Restore Food' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('already has this name');
  });
});

describe('reorder categories', () => {
  it('moves a category at once and says where it is', async () => {
    const { user, api } = await renderCategories();
    server.use(
      http.put(`${URL}/order`, async () => {
        await delay('infinite');
      }),
    );

    await user.click(button('Move Food up'));

    expect(names()).toEqual(['Food', 'Housing', 'Other']);
    expect(screen.getByText('Food is now number 1 of 3.')).toBeInTheDocument();
    expect(api.items[0]?.name).toBe('Housing'); // the server has not answered yet
  });

  it('sends quick moves one after the other and reloads the list only after the last', async () => {
    const { user, api } = await renderCategories();
    let running = 0;
    let overlap = false;
    let reloads = 0;
    server.use(
      http.get(URL, () => {
        reloads++;
        return undefined; // on to the fake API
      }),
      http.put(`${URL}/order`, async () => {
        overlap ||= running > 0;
        running++;
        await delay(150); // longer than the time between the clicks
        running--;
        return undefined;
      }),
    );

    await user.click(button('Move Housing down'));
    await user.click(button('Move Housing down'));

    await waitFor(() => {
      expect(api.requests).toEqual([
        'PUT order ["Food","Housing","Other"]',
        'PUT order ["Food","Other","Housing"]',
      ]);
    });
    await waitFor(() => {
      expect(reloads).toBeGreaterThan(0);
    });
    expect(reloads).toBe(1);
    expect(overlap).toBe(false);
    expect(names()).toEqual(['Food', 'Other', 'Housing']);
  });

  it('does nothing at the ends, but keeps the focus there', async () => {
    const { user, api } = await renderCategories();

    await user.click(button('Move Housing up'));

    expect(button('Move Housing up')).toHaveFocus();
    expect(button('Move Housing up')).toHaveAttribute('aria-disabled', 'true');
    expect(api.requests).toEqual([]);
  });

  it('goes back to the order of the server when it fails', async () => {
    const { user } = await renderCategories();
    server.use(
      http.put(`${URL}/order`, () => problem(422, 'category-order-mismatch')),
      http.get(URL, () => HttpResponse.json({ items: [] }), { once: true }),
    );

    await user.click(button('Move Food up'));

    expect(await screen.findByRole('alert')).toHaveTextContent('changed elsewhere');
    await waitFor(() => {
      expect(screen.queryByText('Food')).not.toBeInTheDocument();
    });
  });
});
