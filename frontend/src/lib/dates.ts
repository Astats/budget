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
