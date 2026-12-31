// Plain functions behind the activity lists and the dashboard: no React here, so all of it is unit-tested.
import type { Transaction, WalletSpending, WalletSummary } from './api';
import { minus } from './money';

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

/** The row title: "To Bob", "From …", "Money added", "Withdrawal". */
export function titleOf(t: Transaction): string {
  const other = t.counterpartyEmail ? displayName(t.counterpartyEmail) : 'another user';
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

const HEADINGS = { sent: 'Money sent', received: 'Money received', added: 'Money added', withdrawn: 'Withdrawal' } as const;

/** The heading of a payment's details. Only its sender ever sees a refused one: a transfer or a withdrawal. */
export function headingOf(t: Transaction): string {
  if (t.status === 'FAILED') return t.type === 'WITHDRAWAL' ? 'Withdrawal refused' : 'Payment refused';
  return HEADINGS[kindOf(t)];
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

/** The short line under the balance, by how many rupees there are. It only compares the figure, never adds to it. */
export function balanceQuip(balance: string): string {
  const rupees = Number(balance);
  if (rupees === 0) return 'your wallet is on a detox.';
  if (rupees < 100) return 'running on fumes, bestie.';
  if (rupees < 1000) return 'ramen era. no shame.';
  if (rupees < 10000) return 'snacks covered. dreams pending.';
  if (rupees < 50000) return 'look at you, being responsible.';
  if (rupees <= 100000) return 'the group trip is on you.';
  return 'you\'ll still split the auto fare.';
}

/**
 * The parts of the "where it went" ring, which is 100 long: where each starts, how long it is drawn, its share in words
 * and its colour. Withdrawals keep colour 0 and "Everyone else" the grey 5; people take 1 to 4. A tiny part still
 * shows as a sliver, and a gap separates the parts unless there is only one.
 */
export function ringOf(spending: Pick<WalletSpending, 'total' | 'items' | 'other'>) {
  const all = spending.items.map((item) => ({ name: item.email ?? 'Withdrawn', amount: item.amount, person: item.email !== null }));
  if (Number(spending.other) > 0) all.push({ name: 'Everyone else', amount: spending.other, person: false });
  let start = 0;
  let people = 0;
  return all.map(({ name, amount, person }) => {
    const share = (Number(amount) / Number(spending.total)) * 100;
    const part = {
      name,
      title: person ? displayName(name) : name,
      email: person ? name : null,
      amount,
      percent: share < 1 ? 'under 1%' : `${Math.round(share)}%`,
      hue: person ? ++people : name === 'Withdrawn' ? 0 : 5,
      start,
      length: all.length === 1 ? 100 : Math.max(0.4, share - 0.8),
    };
    start += share;
    return part;
  });
}

/** How the user's monthly limit stands, also after `paying` more. Null when they set none. The warning starts at 80%. */
export function limitOf({ spendingLimit, spentThisMonth }: Pick<WalletSummary, 'spendingLimit' | 'spentThisMonth'>, paying = '0') {
  if (spendingLimit === null) return null;
  const left = minus(minus(spendingLimit, spentThisMonth), paying);
  const percent = Math.floor((1 - Number(left) / Number(spendingLimit)) * 100 + 1e-9);
  return { amount: spendingLimit, left, percent, state: Number(left) < 0 ? 'over' : percent >= 80 ? 'near' : 'fine' } as const;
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
