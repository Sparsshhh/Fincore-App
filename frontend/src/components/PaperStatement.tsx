import { createPortal } from 'react-dom';
import type { StatementEntry } from '../api';
import { formatMoney, formatNumber } from '../money';
import { indiaTime, totalsOf } from '../statement';

/** The statement as it is printed or saved as a PDF. Never on screen: styles.css shows it on paper, and there only it. */
export function PaperStatement({ entries, period, email, currency }: {
  entries: StatementEntry[];
  period: string;
  email: string;
  currency: string;
}) {
  const totals = totalsOf(entries);
  return createPortal(
    <section className="paper">
      <h1>FinCore statement</h1>
      <p>{period}, {email}</p>
      <dl>
        <div><dt>Opening balance</dt><dd>{formatMoney(totals.opening, currency)}</dd></div>
        <div><dt>Received</dt><dd>{formatMoney(totals.received, currency)}</dd></div>
        <div><dt>Paid out</dt><dd>{formatMoney(totals.paidOut, currency)}</dd></div>
        <div><dt>Closing balance</dt><dd>{formatMoney(totals.closing, currency)}</dd></div>
      </dl>
      <table>
        <thead>
          <tr><th>Date (India)</th><th>Entry</th><th>Paid out</th><th>Received</th><th>Balance</th></tr>
        </thead>
        <tbody>
          {entries.map((e) => (
            <tr key={e.entryId}>
              <td>{indiaTime(e.createdAt)}</td>
              <td>#{e.transactionId}{e.remarks && ` ${e.remarks}`}</td>
              <td>{e.direction === 'DEBIT' && formatNumber(e.amount)}</td>
              <td>{e.direction === 'CREDIT' && formatNumber(e.amount)}</td>
              <td>{formatNumber(e.balanceAfter)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>,
    document.body,
  );
}
