import { Inbox } from 'lucide-react';
import { useEffect, useState } from 'react';
import { api, ApiError, type Transaction, type Wallet, type WalletSummary } from '../../api';
import { displayName, greeting, passbookLines, type PassbookLine } from '../../activity';
import { formatMoney, formatNumber, formatShortDate } from '../../money';
import { useSession } from '../../session';
import { ErrorNotice } from '../ErrorNotice';
import { TransactionDialog } from '../TransactionList';
import { Balance, EmptyState, SkeletonRows } from '../ui';

const ROWS = 8;

/**
 * Home is a passbook page: dated ledger entries with money paid out and money received in their own columns and the
 * balance right after each one, as a paper passbook prints them. The large balance above is the balance after the
 * newest line, so the page visibly adds up. Refused payments moved no money, so they have no ledger entry and are not
 * on this page; they are in Activity.
 */
export function HomePage({ wallet, summary, walletError }: {
  wallet: Wallet | null;
  summary: WalletSummary | null;
  walletError: ApiError | null;
}) {
  const { session, authed, version, go } = useSession();
  const [lines, setLines] = useState<PassbookLine[] | null>(null);
  const [error, setError] = useState<ApiError | null>(null);
  const [selected, setSelected] = useState<Transaction | null>(null);

  useEffect(() => {
    let current = true;
    setError(null);
    // The statement has the amounts and running balances; the history has the names of the payments.
    Promise.all([authed(api.statement(session.token)), authed(api.history(session.token))])
      .then(([statement, history]) => current && setLines(passbookLines(statement.content, history.content).slice(0, ROWS)))
      .catch((caught: unknown) => current && caught instanceof ApiError && setError(caught));
    return () => {
      current = false;
    };
  }, [session.token, version, authed]);

  const today = new Intl.DateTimeFormat('en-IN', { weekday: 'long', day: 'numeric', month: 'long' }).format(new Date());

  return (
    <div className="page">
      <header className="page-header">
        <div>
          <h1>{greeting(new Date().getHours())}, {displayName(session.email)}</h1>
          <p className="text-2">{today}</p>
        </div>
      </header>

      <Balance amount={wallet?.balance ?? null} currency={wallet?.currency ?? 'INR'} />

      <section className="passbook" aria-labelledby="passbook-title">
        <div className="pb-head">
          <h2 id="passbook-title">Your passbook</h2>
          <div className="actions">
            <button type="button" className="button button-primary" onClick={() => go('send')}>Send</button>
            <button type="button" className="button button-secondary" onClick={() => go('add')}>Add money</button>
            <button type="button" className="button button-secondary" onClick={() => go('withdraw')}>Withdraw</button>
          </div>
        </div>

        <div className="pb-cols" aria-hidden="true">
          <span>Date</span>
          <span>Details</span>
          <span className="num">Paid out</span>
          <span className="num">Received</span>
          <span className="num">Balance</span>
        </div>

        {lines === null && !error && <SkeletonRows rows={4} />}
        <ErrorNotice error={error} />
        {lines && lines.length === 0 && (
          <EmptyState icon={Inbox} title="No entries yet" text="Add money, then send it to anyone with a FinCore account." />
        )}
        {lines && lines.length > 0 && (
          <ol className="pb-rows">
            {lines.map(({ entry, transaction, title }) => {
              const out = entry.direction === 'DEBIT';
              return (
                <li key={entry.entryId}>
                  <button type="button" className="pb-row" disabled={transaction === null} onClick={() => transaction && setSelected(transaction)}>
                    <span className="pb-date">{formatShortDate(entry.createdAt)}</span>
                    <span className="pb-title">{title}{entry.remarks && <span className="pb-note">{entry.remarks}</span>}</span>
                    <span className="pb-out num">
                      {out && (<><span className="sr">Paid out </span>{formatNumber(entry.amount)}</>)}
                    </span>
                    <span className="pb-in num">
                      {!out && (<><span className="sr">Received </span>{formatNumber(entry.amount)}</>)}
                    </span>
                    <span className="pb-bal num"><span className="sr">Balance after </span>{formatNumber(entry.balanceAfter)}</span>
                  </button>
                </li>
              );
            })}
          </ol>
        )}

        <div className="pb-foot">
          <p className="text-2 small">
            {summary
              ? `In the last ${summary.days} days you received ${formatMoney(summary.moneyIn, summary.currency)} and paid out ${formatMoney(summary.moneyOut, summary.currency)}.`
              : ' '}
          </p>
          <p className="pb-links">
            <a className="link" href="#/activity">All activity, with refused payments</a>
            <a className="link" href="#/statement">Full statement</a>
          </p>
          <ErrorNotice error={walletError} />
        </div>
      </section>

      <TransactionDialog transaction={selected} onClose={() => setSelected(null)} />
    </div>
  );
}
