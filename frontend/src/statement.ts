// The downloaded statement: plain functions, so all of it is unit-tested. Oldest entry first, like a bank's.
import type { StatementEntry } from './api';

/** Days and months are India's everywhere, as on the server (decision 0056). */
const INDIA = 'Asia/Kolkata';

const paise = (amount: string) => Math.round(Number(amount) * 100);
const rupees = (amount: number) => (amount / 100).toFixed(2);

/** "2026-12-31 14:05" */
export function indiaTime(iso: string): string {
  return new Intl.DateTimeFormat('sv-SE', { timeZone: INDIA, dateStyle: 'short', timeStyle: 'short' }).format(new Date(iso));
}

/** This month and the ones before it, newest first, as the server wants them: "2026-12". */
export function lastMonths(count: number, now: Date = new Date()): string[] {
  const [year, month] = indiaTime(now.toISOString()).split('-').map(Number) as [number, number];
  return Array.from({ length: count }, (_, back) => new Date(Date.UTC(year, month - 1 - back, 1)).toISOString().slice(0, 7));
}

/** "December 2026" */
export function monthName(month: string): string {
  return new Intl.DateTimeFormat('en-IN', { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(`${month}-01`));
}

/** The four figures above the entries. The opening balance is the first entry's balance with that entry undone. */
export function totalsOf(entries: StatementEntry[]) {
  const sum = (direction: string) => entries.reduce((all, e) => all + (e.direction === direction ? paise(e.amount) : 0), 0);
  const received = sum('CREDIT');
  const paidOut = sum('DEBIT');
  const closing = paise(entries.at(-1)?.balanceAfter ?? '0');
  return { opening: rupees(closing - received + paidOut), received: rupees(received), paidOut: rupees(paidOut), closing: rupees(closing) };
}

/** A note is typed by people, also by strangers: one that starts like a formula must not run when a spreadsheet opens it. */
function cell(text: string): string {
  const safe = /^[=+\-@\t\r]/.test(text) ? `'${text}` : text;
  return `"${safe.replaceAll('"', '""')}"`;
}

/** The BOM makes Excel read it as UTF-8. */
export function csvOf(entries: StatementEntry[]): string {
  const rows = entries.map((e) => [
    indiaTime(e.createdAt), e.transactionId, cell(e.remarks ?? ''),
    e.direction === 'DEBIT' ? e.amount : '', e.direction === 'CREDIT' ? e.amount : '', e.balanceAfter,
  ].join(','));
  return `\uFEFF${['Date (India),Transaction,Note,Paid out,Received,Balance', ...rows].join('\r\n')}\r\n`;
}
