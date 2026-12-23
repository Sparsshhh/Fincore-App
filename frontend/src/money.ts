// Amounts stay strings end to end. The browser only checks the shape (the server checks again, and is the authority)
// and formats them for display; it never does arithmetic on money.

const AMOUNT = /^\d+(\.\d{1,2})?$/;
const MAX_AMOUNT = 1_000_000_000; // the server's per-request maximum, 1,000,000,000.00

/** Returns why the amount cannot be sent, or null when it looks fine. */
export function amountProblem(input: string): string | null {
  const value = input.trim();
  if (value === '') return 'Enter an amount.';
  if (!AMOUNT.test(value)) return 'Use digits only, with at most 2 decimals, like 250 or 99.50.';
  const number = Number(value);
  if (number < 0.01) return 'The smallest amount is 0.01.';
  if (number > MAX_AMOUNT) return 'The largest amount is 1,000,000,000.00.';
  return null;
}

/** Adds a quick-amount chip to what is typed so far: "100" plus "500" is "600". Whole paise are added as integers, so no float drift. */
export function addToAmount(current: string, add: string): string {
  const value = current.trim();
  const base = AMOUNT.test(value) ? Math.round(Number(value) * 100) : 0;
  const total = Math.min(base + Math.round(Number(add) * 100), MAX_AMOUNT * 100);
  const text = (total / 100).toFixed(2);
  return text.endsWith('.00') ? text.slice(0, -3) : text.replace(/0$/, '');
}

/** "₹1,25,000.50" for INR, using the Indian grouping; the input is the server's string. */
export function formatMoney(amount: string, currency: string): string {
  const number = Number(amount);
  if (!Number.isFinite(number)) return `${amount} ${currency}`;
  return new Intl.NumberFormat('en-IN', {
    style: 'currency',
    currency,
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(number);
}

/** An amount split for display: the symbol, the whole part and the paise, so a screen can set the paise smaller. */
export function moneyParts(amount: string, currency: string): { symbol: string; whole: string; fraction: string } | null {
  const number = Number(amount);
  if (!Number.isFinite(number)) return null;
  const parts = new Intl.NumberFormat('en-IN', { style: 'currency', currency, minimumFractionDigits: 2, maximumFractionDigits: 2 }).formatToParts(number);
  const join = (types: string[]) => parts.filter((x) => types.includes(x.type)).map((x) => x.value).join('');
  return { symbol: join(['minusSign', 'currency']), whole: join(['integer', 'group']), fraction: join(['decimal', 'fraction']) };
}

/** Digits only, Indian grouping and two decimals ("1,25,000.50"), for ledger columns where the heading names the unit. */
export function formatNumber(amount: string): string {
  const number = Number(amount);
  if (!Number.isFinite(number)) return amount;
  return new Intl.NumberFormat('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(number);
}

/** "4 Dec", with the year only when it is not the current one. */
export function formatShortDate(iso: string, now: Date = new Date()): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  const sameYear = date.getFullYear() === now.getFullYear();
  return new Intl.DateTimeFormat('en-IN', sameYear ? { day: 'numeric', month: 'short' } : { day: 'numeric', month: 'short', year: 'numeric' }).format(date);
}

/** A short local date and time for a list row. */
export function formatWhen(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeStyle: 'short' }).format(date);
}

/** Just the local time, for rows already grouped under a day heading: "9:04 pm". */
export function formatTime(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return new Intl.DateTimeFormat('en-IN', { timeStyle: 'short' }).format(date);
}

/** Plain-language text for a stored failure reason such as INSUFFICIENT_BALANCE. */
export function describeFailure(reason: string | null): string {
  switch (reason) {
    case 'INSUFFICIENT_BALANCE':
      return 'Not enough balance';
    case 'BALANCE_LIMIT_EXCEEDED':
      return 'Over the wallet limit';
    case 'RECEIVER_LIMIT_EXCEEDED':
      return 'Their wallet cannot take this amount';
    case 'MONTHLY_TOPUP_LIMIT_EXCEEDED':
      return 'Over the monthly top-up limit';
    case 'CURRENCY_MISMATCH':
      return 'Currency mismatch';
    case null:
      return '';
    default:
      return reason.replaceAll('_', ' ').toLowerCase();
  }
}
