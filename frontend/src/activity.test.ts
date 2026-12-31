import { describe, expect, it } from 'vitest';
import type { Transaction } from './api';
import { dayLabel, displayName, greeting, groupByDay, headingOf, kindOf, looksLikeEmail, pairOf, recentRecipients, titleOf, ringOf, balanceQuip, limitOf } from './activity';

function tx(overrides: Partial<Transaction>): Transaction {
  return {
    id: 1,
    type: 'TRANSFER',
    status: 'COMPLETED',
    amount: '10.00',
    currency: 'INR',
    direction: 'SENT',
    counterpartyEmail: 'bob@example.com',
    failureReason: null,
    remarks: null,
    createdAt: '2026-12-04T10:00:00Z',
    completedAt: '2026-12-04T10:00:00Z',
    ...overrides,
  };
}

describe('kindOf and titleOf', () => {
  it('never heads a refused payment as money that moved', () => {
    const refused = [tx({ status: 'FAILED' }), tx({ type: 'WITHDRAWAL', status: 'FAILED' })];
    expect(refused.map(headingOf)).toEqual(['Payment refused', 'Withdrawal refused']);
    expect(headingOf(tx({}))).toBe('Money sent');
  });

  it('describe each movement from the user side', () => {
    expect(kindOf(tx({}))).toBe('sent');
    expect(titleOf(tx({}))).toBe('To Bob');
    expect(kindOf(tx({ direction: 'RECEIVED' }))).toBe('received');
    expect(titleOf(tx({ direction: 'RECEIVED' }))).toBe('From Bob');
    expect(titleOf(tx({ type: 'DEPOSIT', direction: 'RECEIVED', counterpartyEmail: null }))).toBe('Money added');
    expect(titleOf(tx({ type: 'WITHDRAWAL', counterpartyEmail: null }))).toBe('Withdrawal');
  });
});

describe('dayLabel and groupByDay', () => {
  const now = new Date(2026, 11, 4, 15, 0); // 4 Dec 2026, 3 pm local time

  it('says Today, Yesterday, or the date', () => {
    expect(dayLabel(new Date(2026, 11, 4, 0, 5).toISOString(), now)).toBe('Today');
    expect(dayLabel(new Date(2026, 11, 3, 23, 59).toISOString(), now)).toBe('Yesterday');
    expect(dayLabel(new Date(2026, 10, 30, 12, 0).toISOString(), now)).toBe('30 Nov 2026');
  });

  it('keeps the order and starts a new group when the day changes', () => {
    const rows = [
      { createdAt: new Date(2026, 11, 4, 12).toISOString(), id: 'a' },
      { createdAt: new Date(2026, 11, 4, 9).toISOString(), id: 'b' },
      { createdAt: new Date(2026, 11, 3, 18).toISOString(), id: 'c' },
    ];
    const groups = groupByDay(rows, now);
    expect(groups.map((g) => g.label)).toEqual(['Today', 'Yesterday']);
    expect(groups[0]!.items.map((r) => r.id)).toEqual(['a', 'b']);
    expect(groupByDay([], now)).toEqual([]);
  });
});

describe('recentRecipients', () => {
  it('lists completed outgoing transfers, newest first, each person once', () => {
    const list = [
      tx({ counterpartyEmail: 'bob@example.com' }),
      tx({ counterpartyEmail: 'cat@example.com' }),
      tx({ counterpartyEmail: 'bob@example.com' }),
      tx({ counterpartyEmail: 'dan@example.com', status: 'FAILED' }),
      tx({ counterpartyEmail: 'eve@example.com', direction: 'RECEIVED' }),
      tx({ type: 'DEPOSIT', counterpartyEmail: null }),
    ];
    expect(recentRecipients(list)).toEqual(['bob@example.com', 'cat@example.com']);
    expect(recentRecipients(list, 1)).toEqual(['bob@example.com']);
  });
});

describe('greeting, displayName, looksLikeEmail', () => {
  it('greets by the time of day', () => {
    expect(greeting(8)).toBe('Good morning');
    expect(greeting(13)).toBe('Good afternoon');
    expect(greeting(21)).toBe('Good evening');
  });

  it('makes a first name from the email', () => {
    expect(displayName('alice.ui@example.com')).toBe('Alice');
    expect(displayName('BOB_smith@example.com')).toBe('Bob');
    expect(displayName('42@example.com')).toBe('42');
  });

  it('catches an obviously broken address', () => {
    expect(looksLikeEmail('bob@example.com')).toBe(true);
    expect(looksLikeEmail(' bob@example.com ')).toBe(true);
    expect(looksLikeEmail('bob@example')).toBe(false);
    expect(looksLikeEmail('bob example.com')).toBe(false);
  });
});

describe('balanceQuip', () => {
  it('changes line at each step of the balance', () => {
    const steps = ['0.00', '0.01', '99.99', '100.00', '999.99', '1000.00', '9999.99', '10000.00', '49999.99', '50000.00', '100000.00', '100000.01'];
    expect(steps.map((b) => balanceQuip(b).split(/[ ,.]/)[0])).toEqual(
      ['your', 'running', 'running', 'ramen', 'ramen', 'snacks', 'snacks', 'look', 'look', 'the', 'the', "you'll"],
    );
  });
});

describe('ringOf', () => {
  it('lays the parts end to end, with fixed colours and a sliver for a tiny one', () => {
    const items = [{ email: 'bob@example.com', amount: '50.00' }, { email: null, amount: '30.00' }, { email: 'eve@example.com', amount: '0.10' }];
    const parts = ringOf({ total: '100.00', items, other: '19.90' });
    expect(parts.map((p) => [p.name, p.percent, p.hue])).toEqual([
      ['bob@example.com', '50%', 1],
      ['Withdrawn', '30%', 0],
      ['eve@example.com', 'under 1%', 2],
      ['Everyone else', '20%', 5],
    ]);
    expect(parts.map((p) => Math.round(p.start * 10) / 10)).toEqual([0, 50, 80, 80.1]);
    expect(parts[2]!.length).toBe(0.4);
  });

  it('is one closed ring for a single receiver, and nothing without payments', () => {
    expect(ringOf({ total: '5.00', items: [{ email: null, amount: '5.00' }], other: '0.00' })[0]).toMatchObject({ percent: '100%', length: 100 });
    expect(ringOf({ total: '0.00', items: [], other: '0.00' })).toEqual([]);
  });
});

describe('pairOf', () => {
  it('names who paid out and who received, for every kind of payment', () => {
    expect(pairOf(tx({}))).toEqual({ from: 'Your wallet', to: 'bob@example.com' });
    expect(pairOf(tx({ direction: 'RECEIVED' }))).toEqual({ from: 'bob@example.com', to: 'Your wallet' });
    expect(pairOf(tx({ type: 'DEPOSIT', direction: 'RECEIVED', counterpartyEmail: null }))).toEqual({ from: 'FinCore', to: 'Your wallet' });
    expect(pairOf(tx({ type: 'WITHDRAWAL', counterpartyEmail: null }))).toEqual({ from: 'Your wallet', to: 'FinCore' });
  });
});

describe('limitOf', () => {
  const spent = (spentThisMonth: string) => ({ spendingLimit: '1000.00', spentThisMonth });
  it('warns from 80% and says when it is over, exactly at the edges', () => {
    expect(limitOf(spent('799.99'))).toMatchObject({ state: 'fine', percent: 79, left: '200.01' });
    expect(limitOf(spent('800.00'))).toMatchObject({ state: 'near', percent: 80 });
    expect(limitOf(spent('1000.00'))).toMatchObject({ state: 'near', percent: 100, left: '0.00' });
    expect(limitOf(spent('1000.01'))).toMatchObject({ state: 'over', left: '-0.01' });
  });
  it('counts a payment about to be made, and is nothing without a limit', () => {
    expect(limitOf(spent('990.00'), '10')?.state).toBe('near');
    expect(limitOf(spent('990.00'), '10.5')?.state).toBe('over');
    expect(limitOf({ spendingLimit: null, spentThisMonth: '5.00' })).toBeNull();
  });
});
