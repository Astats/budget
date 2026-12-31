import { currencyDecimals } from './currencies';

/*
 * Amounts are integers of minor units (AD9). Text becomes a number only as whole minor units, by way
 * of bigint: parseFloat and Number( are banned in this file by lint.
 */

/** Largest amount the API accepts, in minor units. */
export const MAX_AMOUNT_MINOR = 10_000_000_000_000n;

export type AmountError =
  'empty' | 'invalid' | 'negative' | 'zero' | 'tooManyDecimals' | 'tooLarge';

export type ParsedAmount = { amountMinor: number } | { error: AmountError };

/** All kinds of spaces become a plain one: locales group digits with several of them. */
const plainSpaces = (text: string) => text.replace(/\s/g, ' ');

const escapeRegExp = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

function separators(locale: string): { decimal: string; group: string } {
  const parts = new Intl.NumberFormat(locale, { numberingSystem: 'latn' }).formatToParts(1234567.5);
  const find = (type: string, fallback: string) =>
    parts.find((part) => part.type === type)?.value ?? fallback;
  return { decimal: find('decimal', '.'), group: plainSpaces(find('group', ',')) };
}

/** Takes the currency's code and symbols out of what the user typed. */
function withoutCurrency(text: string, currency: string, locale: string): string {
  const symbols = (['symbol', 'narrowSymbol'] as const).flatMap((currencyDisplay) =>
    new Intl.NumberFormat(locale, { style: 'currency', currency, currencyDisplay })
      .formatToParts(1)
      .filter(({ type }) => type === 'currency')
      .map(({ value }) => value.normalize('NFKC')),
  );
  return [currency, ...symbols]
    .sort((a, b) => b.length - a.length) // "US$" before "$"
    .reduce((rest, symbol) => rest.replace(symbol, ' '), text)
    .trim();
}

/**
 * Reads an amount as people of this locale write it: "1,234.56" in en-US, "1.234,56" in de-DE,
 * "1 234,56" in fr-FR. Anything ambiguous is refused, never guessed.
 */
export function parseAmount(input: string, currency: string, locale: string): ParsedAmount {
  // NFKC turns full-width digits, which Japanese keyboards produce, into ordinary ones.
  const text = withoutCurrency(plainSpaces(input.normalize('NFKC')), currency, locale);
  if (!text) return { error: 'empty' };
  if (/^[-−–(]|[-−)]$/.test(text)) return { error: 'negative' };

  const { decimal, group } = separators(locale);
  const [whole = '', fraction, ...rest] = text.split(decimal);
  const g = /['’]/.test(group) ? "['’]" : escapeRegExp(group); // the Swiss one varies
  // Groups of three, or as in India: 12,34,567.
  // eslint-disable-next-line security/detect-non-literal-regexp -- the separator is escaped
  const wholePattern = new RegExp(`^(\\d*|\\d{1,3}(${g}\\d{3})+|\\d{1,2}(${g}\\d{2})+${g}\\d{3})$`);
  const isNumber =
    rest.length === 0 &&
    wholePattern.test(whole) &&
    (fraction === undefined ? whole !== '' : /^\d+$/.test(fraction));
  if (!isNumber) return { error: 'invalid' };

  const decimals = currencyDecimals(currency);
  if ((fraction ?? '').length > decimals) return { error: 'tooManyDecimals' };
  const minor = BigInt(whole.replace(/\D/g, '') + (fraction ?? '').padEnd(decimals, '0'));
  if (minor === 0n) return { error: 'zero' };
  if (minor > MAX_AMOUNT_MINOR) return { error: 'tooLarge' };
  // eslint-disable-next-line no-restricted-syntax -- exact: a whole number far below 2^53
  return { amountMinor: Number(minor) };
}

/** Exact decimal string, for example "-1234.56". */
function toDecimal(amountMinor: number | bigint, currency: string): Intl.StringNumericLiteral {
  const minor = BigInt(amountMinor);
  const decimals = currencyDecimals(currency);
  const digits = String(minor < 0n ? -minor : minor).padStart(decimals + 1, '0');
  const point = digits.length - decimals;
  const fraction = decimals ? `.${digits.slice(point)}` : '';
  return `${minor < 0n ? '-' : ''}${digits.slice(0, point)}${fraction}` as Intl.StringNumericLiteral;
}

/** Minor units as text with the currency, for example "€1,234.56". */
export function formatAmount(
  amountMinor: number | bigint,
  currency: string,
  locale: string,
  options: Pick<Intl.NumberFormatOptions, 'signDisplay'> = {},
): string {
  const decimals = currencyDecimals(currency);
  return new Intl.NumberFormat(locale, {
    ...options,
    style: 'currency',
    currency,
    minimumFractionDigits: decimals,
    maximumFractionDigits: decimals,
  }).format(toDecimal(amountMinor, currency));
}

/** Minor units as a user of this locale would type them. `parseAmount` reads the result back. */
export function formatAmountInput(amountMinor: number, currency: string, locale: string): string {
  const decimals = currencyDecimals(currency);
  return new Intl.NumberFormat(locale, {
    numberingSystem: 'latn',
    minimumFractionDigits: decimals,
    maximumFractionDigits: decimals,
  }).format(toDecimal(amountMinor, currency));
}
