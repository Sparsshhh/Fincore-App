import { describe, expect, it } from 'vitest';
import { amountProblem, describeFailure, formatMoney, formatNumber, formatShortDate, moneyParts, addToAmount } from './money';

describe('amountProblem', () => {
  it.each(['1', '250', '99.5', '99.50', '0.01', ' 10.00 ', '1000000000', '1000000000.00'])('accepts %s', (value) => {
    expect(amountProblem(value)).toBeNull();
  });

  it.each([
    ['', 'Enter an amount.'],
    ['   ', 'Enter an amount.'],
    ['abc', 'Use digits only'],
    ['1.234', 'Use digits only'],
    ['-5', 'Use digits only'],
    ['1e3', 'Use digits only'],
    ['1,000', 'Use digits only'],
    ['0', 'The smallest amount is 0.01.'],
    ['0.00', 'The smallest amount is 0.01.'],
    ['1000000000.01', 'The largest amount'],
  ])('refuses %j', (value, message) => {
    expect(amountProblem(value)).toContain(message);
  });
});

describe('formatMoney', () => {
  it('formats INR with Indian grouping and two decimals', () => {
    expect(formatMoney('125000.5', 'INR')).toBe('₹1,25,000.50');
    expect(formatMoney('0.00', 'INR')).toBe('₹0.00');
  });

  it('shows a value it cannot read as it is, rather than NaN', () => {
    expect(formatMoney('oops', 'INR')).toBe('oops INR');
  });
});

describe('describeFailure', () => {
  it('has plain words for the known reasons and a readable fallback', () => {
    expect(describeFailure('INSUFFICIENT_BALANCE')).toBe('Not enough balance');
    expect(describeFailure('SOMETHING_NEW')).toBe('something new');
    expect(describeFailure(null)).toBe('');
  });
});

describe('formatNumber and formatShortDate', () => {
  it('formats ledger columns with Indian grouping and no symbol', () => {
    expect(formatNumber('125000.5')).toBe('1,25,000.50');
    expect(formatNumber('0')).toBe('0.00');
    expect(formatNumber('oops')).toBe('oops');
  });

  it('leaves the year out only for the current year', () => {
    const now = new Date(2026, 11, 7);
    expect(formatShortDate(new Date(2026, 11, 4, 12).toISOString(), now)).toBe('4 Dec');
    expect(formatShortDate(new Date(2025, 11, 4, 12).toISOString(), now)).toBe('4 Dec 2025');
  });
});

describe('moneyParts', () => {
  it('splits symbol, whole rupees with Indian grouping, and paise', () => {
    expect(moneyParts('125000.5', 'INR')).toEqual({ symbol: '₹', whole: '1,25,000', fraction: '.50' });
  });
  it('gives null for a non-number', () => {
    expect(moneyParts('abc', 'INR')).toBeNull();
  });
});

describe('addToAmount', () => {
  it('adds chips together, and starts from zero for an empty or invalid field', () => {
    expect(addToAmount('', '100')).toBe('100');
    expect(addToAmount('100', '500')).toBe('600');
    expect(addToAmount('99.5', '100')).toBe('199.5');
    expect(addToAmount('abc', '500')).toBe('500');
  });
  it('never goes over the maximum', () => {
    expect(addToAmount('1000000000', '5000')).toBe('1000000000');
  });
});
