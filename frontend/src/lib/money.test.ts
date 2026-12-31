import { describe, expect, it } from 'vitest';

import { LOCALE_OPTIONS } from '@/i18n';

import { CURRENCIES, currencyDecimals } from './currencies';
import { formatAmount, formatAmountInput, parseAmount } from './money';

const NBSP = '\u00a0';
const NNBSP = '\u202f';

describe('currencyDecimals', () => {
  it.each([
    ['JPY', 0],
    ['EUR', 2],
    ['KWD', 3],
    ['CLF', 4],
    // Intl says 0 for these, and for IQD too: java.util.Currency is what counts.
    ['HUF', 2],
    ['IDR', 2],
    ['IQD', 3],
  ])('%s has %i', (code, decimals) => {
    expect(currencyDecimals(code)).toBe(decimals);
  });
});

describe('parseAmount', () => {
  it.each([
    ['1234.56', 'EUR', 'en-US', 123456],
    ['1,234.56', 'EUR', 'en-US', 123456],
    ['1,234,567.89', 'EUR', 'en-US', 123456789],
    ['1.234,56', 'EUR', 'de-DE', 123456],
    ['1234,56', 'EUR', 'de-DE', 123456],
    ['1.234', 'EUR', 'de-DE', 123400],
    [`1${NNBSP}234,56`, 'EUR', 'fr-FR', 123456],
    ['1 234,56', 'EUR', 'fr-FR', 123456],
    [`1${NBSP}234,56`, 'EUR', 'lv-LV', 123456],
    ['1 234,56', 'EUR', 'lv-LV', 123456],
    ["1'234.56", 'CHF', 'de-CH', 123456],
    ['1’234.56', 'CHF', 'de-CH', 123456],
    ['12,34,567.00', 'INR', 'en-IN', 123456700],
    ['0.01', 'EUR', 'en-US', 1],
    ['.5', 'EUR', 'en-US', 50],
    ['12', 'EUR', 'en-US', 1200],
    ['12.5', 'EUR', 'en-US', 1250],
    ['  42.10  ', 'EUR', 'en-US', 4210],
    ['007.00', 'EUR', 'en-US', 700],
    ['1500', 'JPY', 'ja-JP', 1500],
    ['1,500', 'JPY', 'en-US', 1500],
    ['1.234', 'KWD', 'en-US', 1234],
    ['0.001', 'KWD', 'en-US', 1],
    ['1500.25', 'HUF', 'en-US', 150025],
    ['€1,234.56', 'EUR', 'en-US', 123456],
    ['1.234,56 €', 'EUR', 'de-DE', 123456],
    ['EUR 10.00', 'EUR', 'en-US', 1000],
    ['US$5.25', 'USD', 'en-GB', 525],
    ['￥1,500', 'JPY', 'ja-JP', 1500],
    ['１２３', 'EUR', 'en-US', 12300],
    // Every float calculation of these is off by one.
    ['1.15', 'EUR', 'en-US', 115],
    ['4.35', 'EUR', 'en-US', 435],
    ['1.005', 'KWD', 'en-US', 1005],
    ['100000000000.00', 'EUR', 'en-US', 10_000_000_000_000],
  ])('reads %j (%s, %s) as %i', (input, currency, locale, amountMinor) => {
    expect(parseAmount(input, currency, locale)).toEqual({ amountMinor });
  });

  it.each([
    ['', 'empty'],
    ['   ', 'empty'],
    ['€', 'empty'],
    ['0', 'zero'],
    ['0.00', 'zero'],
    ['-1', 'negative'],
    ['−5', 'negative'],
    ['(5.00)', 'negative'],
    ['5-', 'negative'],
    ['-€5.00', 'negative'],
    ['€-5.00', 'negative'],
    ['NaN', 'invalid'],
    ['Infinity', 'invalid'],
    ['1e5', 'invalid'],
    ['0x10', 'invalid'],
    ['+5', 'invalid'],
    ['12.', 'invalid'],
    ['.', 'invalid'],
    ['1.2.3', 'invalid'],
    ['1,23,4.00', 'invalid'],
    ['1,2345', 'invalid'],
    ['1234,567', 'invalid'],
    ['1.5,000', 'invalid'],
    ['12,34', 'invalid'], // a German twelve euros, not 1,234
    ['1 234.56', 'invalid'],
    ['$5', 'invalid'], // the currency is chosen in its own field
    ['1.234', 'tooManyDecimals'],
    ['100000000000.01', 'tooLarge'],
    ['99999999999999999999999', 'tooLarge'],
  ])('refuses %j in EUR and en-US: %s', (input, error) => {
    expect(parseAmount(input, 'EUR', 'en-US')).toEqual({ error });
  });

  it('refuses decimals in a currency without them', () => {
    expect(parseAmount('1.5', 'JPY', 'en-US')).toEqual({ error: 'tooManyDecimals' });
    expect(parseAmount('1.0', 'JPY', 'en-US')).toEqual({ error: 'tooManyDecimals' });
  });
});

describe('formatAmount', () => {
  it.each([
    [123456, 'EUR', 'en-US', '€1,234.56'],
    [123456, 'EUR', 'de-DE', `1.234,56${NBSP}€`],
    [1500, 'JPY', 'en-US', '¥1,500'],
    [1234567, 'KWD', 'en-US', `KWD${NBSP}1,234.567`],
    [150025, 'HUF', 'en-US', `HUF${NBSP}1,500.25`],
    [5, 'EUR', 'en-US', '€0.05'],
    [-5, 'EUR', 'en-US', '-€0.05'],
    // A number could not hold this sum exactly.
    [12345678901234567891n, 'EUR', 'en-US', '€123,456,789,012,345,678.91'],
  ])('formats %s %s in %s as %j', (minor, currency, locale, expected) => {
    expect(formatAmount(minor, currency, locale)).toBe(expected);
  });

  it('can show a plus sign', () => {
    expect(formatAmount(5000, 'EUR', 'en-US', { signDisplay: 'always' })).toBe('+€50.00');
  });
});

describe('formatAmountInput', () => {
  // The last ones have other digits or separators than the locales in the settings.
  it.each([...LOCALE_OPTIONS, 'de-CH', 'en-IN', 'ar-EG', 'fa-IR'])(
    'writes amounts that parseAmount reads back in %s',
    (locale) => {
      for (const currency of CURRENCIES) {
        for (const amountMinor of [1, 99, 123456, 1234567, 10_000_000_000_000]) {
          const text = formatAmountInput(amountMinor, currency, locale);
          expect(parseAmount(text, currency, locale), text).toEqual({ amountMinor });
        }
      }
    },
  );
});
