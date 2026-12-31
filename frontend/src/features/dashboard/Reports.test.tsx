import { render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';

import type { MonthlyTotal } from '@/api/reports';

import { MonthlyReport } from './Reports';

vi.mock('./DashboardCharts', () => {
  throw new Error('gone after a release');
});

const months: MonthlyTotal[] = [];

it('a report has its table even when the chart can not be loaded', async () => {
  render(<MonthlyReport months={months} currency="EUR" />);

  expect(await screen.findByText(/The chart could not be loaded/)).toBeInTheDocument();
  expect(screen.getByRole('table', { hidden: true })).toBeInTheDocument();
});
