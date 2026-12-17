import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';

import { readUiPrefs } from '@/lib/ui-prefs';
import { allowConsole } from '@/testing/console';

import { App } from './App';
import { ThemeProvider } from './ThemeProvider';

function renderApp() {
  return render(
    <ThemeProvider initialTheme="system">
      <App />
    </ThemeProvider>,
  );
}

describe('App', () => {
  it('greets the user with translated text', () => {
    renderApp();

    expect(screen.getByRole('heading', { level: 1, name: 'Hello Budget' })).toBeInTheDocument();
  });

  it('switches the theme from the labelled select and remembers it', async () => {
    const user = userEvent.setup();
    renderApp();

    await user.selectOptions(screen.getByLabelText('Theme'), 'Dark');

    expect(document.documentElement).toHaveClass('dark');
    expect(screen.getByLabelText('Theme')).toHaveValue('dark');
    expect(readUiPrefs().theme).toBe('dark');
  });

  it('rejects useTheme outside the provider', () => {
    allowConsole(); // React reports the render error on console.error
    expect(() => render(<App />)).toThrow('useTheme must be used inside <ThemeProvider>');
  });
});
