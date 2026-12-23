import { describe, expect, it } from 'vitest';
import type { Transaction } from './api';
import { dayLabel, displayName, greeting, groupByDay, headingOf, kindOf, looksLikeEmail, movePair, pairOf, recentRecipients, titleOf, whereItWent, balanceQuip } from './activity';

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
    expect(titleOf(tx({}))).toBe('To bob@example.com');
    expect(kindOf(tx({ direction: 'RECEIVED' }))).toBe('received');
    expect(titleOf(tx({ direction: 'RECEIVED' }))).toBe('From bob@example.com');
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

describe('whereItWent', () => {
  it('totals completed outgoing payments per person, biggest first, without float drift', () => {
    const list = [
      tx({ counterpartyEmail: 'bob@example.com', amount: '0.10' }),
      tx({ counterpartyEmail: 'bob@example.com', amount: '0.20' }),
      tx({ type: 'WITHDRAWAL', counterpartyEmail: null, amount: '0.60' }),
      tx({ counterpartyEmail: 'dan@example.com', amount: '9.00', status: 'FAILED' }),
      tx({ counterpartyEmail: 'eve@example.com', amount: '9.00', direction: 'RECEIVED' }),
    ];
    expect(whereItWent(list)).toEqual([
      { name: 'Withdrawn', amount: '0.60', share: 1 },
      { name: 'bob@example.com', amount: '0.30', share: 0.5 },
    ]);
    expect(whereItWent([])).toEqual([]);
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

describe('movePair', () => {
  it('names both sides before a payment is made', () => {
    expect(movePair('send', 'bob@example.com')).toEqual({ from: 'Your wallet', to: 'bob@example.com' });
    expect(movePair('add', '')).toEqual({ from: 'FinCore', to: 'Your wallet' });
    expect(movePair('withdraw', '')).toEqual({ from: 'Your wallet', to: 'FinCore' });
  });
});
