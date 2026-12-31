import { describe, expect, it } from 'vitest';
import type { StatementEntry } from './api';
import { csvOf, indiaTime, lastMonths, monthName, totalsOf } from './statement';

const entry = (over: Partial<StatementEntry>): StatementEntry => ({
  entryId: 1, transactionId: 7, direction: 'CREDIT', amount: '100.00', balanceAfter: '150.10', remarks: null,
  createdAt: '2026-11-30T18:30:00Z', ...over,
});

describe('the downloaded statement', () => {
  it('keeps to India time, whatever zone the browser is in', () => {
    expect(indiaTime('2026-11-30T18:30:00Z')).toBe('2026-12-01 00:00');
    expect(lastMonths(3, new Date('2026-12-31T18:29:00Z'))).toEqual(['2026-12', '2026-11', '2026-10']);
    expect(lastMonths(3, new Date('2026-12-31T18:30:00Z'))).toEqual(['2027-01', '2026-12', '2026-11']);
    expect(monthName('2026-12')).toBe('December 2026');
  });

  it('works the opening balance back from the entries', () => {
    const entries = [entry({}), entry({ direction: 'DEBIT', amount: '0.20', balanceAfter: '149.90' })];
    expect(totalsOf(entries)).toEqual({ opening: '50.10', received: '100.00', paidOut: '0.20', closing: '149.90' });
  });

  it('writes a row per entry, and a note can neither break the row nor run as a formula', () => {
    const csv = csvOf([entry({ remarks: 'rent, "May"' }), entry({ direction: 'DEBIT', remarks: '=HYPERLINK("x")' })]);
    expect(csv.split('\r\n')).toEqual([
      '\uFEFFDate (India),Transaction,Note,Paid out,Received,Balance',
      '2026-12-01 00:00,7,"rent, ""May""",,100.00,150.10',
      '2026-12-01 00:00,7,"\'=HYPERLINK(""x"")",100.00,,150.10',
      '',
    ]);
  });
});
