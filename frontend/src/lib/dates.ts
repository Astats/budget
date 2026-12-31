/** The calendar date of `now` on this device, as YYYY-MM-DD. */
export function toIsoDate(now: Date): string {
  const pad = (value: number, width: number) => String(value).padStart(width, '0');
  return [pad(now.getFullYear(), 4), pad(now.getMonth() + 1, 2), pad(now.getDate(), 2)].join('-');
}

/** Formats a calendar date (YYYY-MM-DD). It has no time zone, so none may shift it to another day. */
export function formatDate(isoDate: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeZone: 'UTC' }).format(
    new Date(`${isoDate}T00:00:00Z`),
  );
}

/** Formats a calendar month (YYYY-MM), for example "Dec 2026". */
export function formatMonth(isoMonth: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, {
    month: 'short',
    year: 'numeric',
    timeZone: 'UTC',
  }).format(new Date(`${isoMonth}-01T00:00:00Z`));
}

/** Whether the text is a day that exists, as YYYY-MM-DD. */
export function isIsoDate(text: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(text) || text < '0001') return false;
  const date = new Date(`${text}T00:00:00Z`);
  // Some engines read February 30 as March 2.
  return !Number.isNaN(date.valueOf()) && date.toISOString().startsWith(text);
}

/** First and last day, both inclusive, as YYYY-MM-DD. */
export interface DateRange {
  dateFrom: string;
  dateTo: string;
}

export const DATE_PRESETS = ['this-month', 'last-month', 'this-year', 'last-12-months'] as const;
export type DatePreset = (typeof DATE_PRESETS)[number];

/** The whole months from `first` to `last`, counted from January (0) of the year; -1 is December before it. */
function months(year: number, first: number, last: number): DateRange {
  const iso = (month: number, day: number) =>
    new Date(Date.UTC(year, month, day)).toISOString().slice(0, 10);
  // Day 0 is the last day of the month before.
  return { dateFrom: iso(first, 1), dateTo: iso(last + 1, 0) };
}

/** The days of a preset, seen from `today` (YYYY-MM-DD). */
export function presetRange(preset: DatePreset, today: string): DateRange {
  const date = new Date(`${today}T00:00:00Z`);
  const year = date.getUTCFullYear();
  const month = date.getUTCMonth();
  switch (preset) {
    case 'this-month':
      return months(year, month, month);
    case 'last-month':
      return months(year, month - 1, month - 1);
    case 'this-year':
      return months(year, 0, 11);
    case 'last-12-months':
      return months(year, month - 11, month);
  }
}

/** Why the server would refuse this range (BUILD_PLAN §4.2), if it would. */
export function rangeProblem({ dateFrom, dateTo }: DateRange): 'reversed' | 'tooLong' | undefined {
  if (dateTo < dateFrom) return 'reversed';
  const tenYearsLater = String(Number(dateFrom.slice(0, 4)) + 10).padStart(4, '0');
  return dateTo >= tenYearsLater + dateFrom.slice(4) ? 'tooLong' : undefined;
}
