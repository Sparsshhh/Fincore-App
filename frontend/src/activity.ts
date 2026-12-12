// Plain functions behind the activity lists and the dashboard: no React here, so all of it is unit-tested.
import type { StatementEntry, Transaction } from './api';

/** What a movement was, from the signed-in user's side. */
export type Kind = 'sent' | 'received' | 'added' | 'withdrawn';

export function kindOf(t: Transaction): Kind {
  switch (t.type) {
    case 'DEPOSIT':
      return 'added';
    case 'WITHDRAWAL':
      return 'withdrawn';
    case 'TRANSFER':
      return t.direction === 'SENT' ? 'sent' : 'received';
  }
}

/** The row title: "To bob@example.com", "From …", "Money added", "Withdrawal". */
export function titleOf(t: Transaction): string {
  const other = t.counterpartyEmail ?? 'another user';
  switch (kindOf(t)) {
    case 'sent':
      return `To ${other}`;
    case 'received':
      return `From ${other}`;
    case 'added':
      return 'Money added';
    case 'withdrawn':
      return 'Withdrawal';
  }
}

/** Money leaving the wallet is shown with a minus sign; a refused movement moved nothing either way. */
export function isOutgoing(t: Transaction): boolean {
  return t.direction === 'SENT';
}

function localDay(date: Date): string {
  return `${date.getFullYear()}-${date.getMonth()}-${date.getDate()}`;
}

/** "Today", "Yesterday", or a date such as "2 Dec 2026", in the browser's own time zone. */
export function dayLabel(iso: string, now: Date = new Date()): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  if (localDay(date) === localDay(now)) return 'Today';
  const yesterday = new Date(now);
  yesterday.setDate(now.getDate() - 1);
  if (localDay(date) === localDay(yesterday)) return 'Yesterday';
  return new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' }).format(date);
}

/** Consecutive rows that fall on the same local day, in the order given (the lists are newest first). */
export function groupByDay<T extends { createdAt: string }>(items: T[], now: Date = new Date()): { label: string; items: T[] }[] {
  const groups: { label: string; items: T[] }[] = [];
  for (const item of items) {
    const label = dayLabel(item.createdAt, now);
    const last = groups[groups.length - 1];
    if (last && last.label === label) last.items.push(item);
    else groups.push({ label, items: [item] });
  }
  return groups;
}

/** The people the user sent money to most recently, newest first, each once. Refused transfers do not count. */
export function recentRecipients(transactions: Transaction[], limit = 5): string[] {
  const seen: string[] = [];
  for (const t of transactions) {
    if (t.type !== 'TRANSFER' || t.direction !== 'SENT' || t.status !== 'COMPLETED' || !t.counterpartyEmail) continue;
    if (!seen.includes(t.counterpartyEmail)) seen.push(t.counterpartyEmail);
    if (seen.length === limit) break;
  }
  return seen;
}

/** "Good morning" before noon, "Good afternoon" until 5 pm, then "Good evening". */
export function greeting(hour: number): string {
  if (hour < 12) return 'Good morning';
  if (hour < 17) return 'Good afternoon';
  return 'Good evening';
}

/** A friendly name from an email address: "alice.ui@example.com" gives "Alice". */
export function displayName(email: string): string {
  const local = email.split('@')[0] ?? '';
  const first = local.split(/[._+\-\d]/).find((part) => part.length > 0) ?? local;
  return first ? first.charAt(0).toUpperCase() + first.slice(1).toLowerCase() : email;
}

/** A plausible email address, enough to catch a typo before asking the server. */
export function looksLikeEmail(value: string): boolean {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value.trim());
}

/** One line of the passbook: a ledger entry (with its running balance) and the payment it belongs to, when known. */
export interface PassbookLine {
  entry: StatementEntry;
  transaction: Transaction | null;
  title: string;
}

/**
 * The ledger entries (newest first, each with the balance right after it) with the title of the payment they belong
 * to. A payment missing from `transactions` (older than the page fetched) still gets a plain title from its direction.
 */
export function passbookLines(entries: StatementEntry[], transactions: Transaction[]): PassbookLine[] {
  const byId = new Map(transactions.map((t) => [t.id, t]));
  return entries.map((entry) => {
    const transaction = byId.get(entry.transactionId) ?? null;
    return { entry, transaction, title: transaction ? titleOf(transaction) : entry.direction === 'CREDIT' ? 'Money in' : 'Money out' };
  });
}

/** Both sides of a payment, as the double-entry ledger records them: who it was paid out by and who received it. */
export function pairOf(t: Transaction): { from: string; to: string } {
  const other = t.counterpartyEmail ?? 'another user';
  switch (kindOf(t)) {
    case 'sent':
      return { from: 'Your wallet', to: other };
    case 'received':
      return { from: other, to: 'Your wallet' };
    case 'added':
      return { from: 'FinCore', to: 'Your wallet' };
    case 'withdrawn':
      return { from: 'Your wallet', to: 'FinCore' };
  }
}

/** Both sides of a payment that is about to be made, for the review step: the same pair the ledger will record. */
export function movePair(mode: 'send' | 'add' | 'withdraw', receiver: string): { from: string; to: string } {
  switch (mode) {
    case 'send':
      return { from: 'Your wallet', to: receiver };
    case 'add':
      return { from: 'FinCore', to: 'Your wallet' };
    case 'withdraw':
      return { from: 'Your wallet', to: 'FinCore' };
  }
}
