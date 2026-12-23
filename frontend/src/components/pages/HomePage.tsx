import { Inbox } from 'lucide-react';
import { useEffect, useState } from 'react';
import { api, ApiError, type Transaction, type Wallet, type WalletSummary } from '../../api';
import { balanceQuip, displayName, greeting, whereItWent } from '../../activity';
import { formatMoney } from '../../money';
import { useSession } from '../../session';
import { ErrorNotice } from '../ErrorNotice';
import { TransactionDialog, TransactionRow } from '../TransactionList';
import { Balance, EmptyState, SkeletonRows } from '../ui';

const ROWS = 5;

/** Home: the balance and what to do with it, where the money went, and the latest payments. */
export function HomePage({ wallet, summary, walletError, hidden, onToggleHidden }: {
  wallet: Wallet | null;
  summary: WalletSummary | null;
  walletError: ApiError | null;
  hidden: boolean;
  onToggleHidden: () => void;
}) {
  const { session, authed, version, go } = useSession();
  const [history, setHistory] = useState<Transaction[] | null>(null);
  const [error, setError] = useState<ApiError | null>(null);
  const [selected, setSelected] = useState<Transaction | null>(null);

  useEffect(() => {
    let current = true;
    setError(null);
    authed(api.history(session.token))
      .then((page) => current && setHistory(page.content))
      .catch((caught: unknown) => current && caught instanceof ApiError && setError(caught));
    return () => {
      current = false;
    };
  }, [session.token, version, authed]);

  const today = new Intl.DateTimeFormat('en-IN', { weekday: 'long', day: 'numeric', month: 'long' }).format(new Date());
  const currency = wallet?.currency ?? 'INR';
  const spent = whereItWent(history ?? []);

  return (
    <div className="page">
      <header className="page-header">
        <div>
          <h1>{greeting(new Date().getHours())}, {displayName(session.email)}</h1>
          <p className="text-2">{today}</p>
        </div>
      </header>

      <div className="home-grid">
        <section className="hero" aria-label="Your wallet">
          <Balance amount={wallet?.balance ?? null} currency={currency} hidden={hidden} onToggleHidden={onToggleHidden} />
          {wallet && <p className="quip">{hidden ? 'our lips are sealed.' : balanceQuip(wallet.balance)}</p>}
          <div className="actions">
            <button type="button" className="button button-primary" onClick={() => go('send')}>Send money</button>
            <button type="button" className="button button-secondary" onClick={() => go('add')}>Add money</button>
            <button type="button" className="button button-secondary" onClick={() => go('withdraw')}>Withdraw</button>
          </div>
          <ErrorNotice error={walletError} />
        </section>

        <section className="card spend-card" aria-labelledby="spend-title">
          <div>
            <h2 id="spend-title">Where it went</h2>
            <p className="text-2 small">From your latest payments</p>
          </div>
          {spent.length === 0 ? (
            <p className="quip">{history ? 'nothing spent in these. rare.' : ' '}</p>
          ) : (
            <ul className="spend-list">
              {spent.map((row) => (
                <li key={row.name}>
                  <span className="spend-row">
                    <span className="spend-name" title={row.name}>{row.name}</span>
                    <span className="spend-amount">{formatMoney(row.amount, currency)}</span>
                  </span>
                  <svg width="100%" height="4" aria-hidden="true">
                    <rect className="spend-bar" width={`${Math.max(4, row.share * 100)}%`} height="4" rx="2" />
                  </svg>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>

      <section className="card list-card" aria-labelledby="recent-title">
        <div className="card-head">
          <h2 id="recent-title">Recent</h2>
          <a className="link" href="#/activity">All activity</a>
        </div>
        {history === null && !error && <SkeletonRows rows={4} />}
        <ErrorNotice error={error} />
        {history && history.length === 0 && (
          <EmptyState icon={Inbox} title="Quiet in here" text="Add money, then send it to anyone with a FinCore account." />
        )}
        {history && history.length > 0 && (
          <ul className="tx-list">
            {history.slice(0, ROWS).map((t) => (
              <TransactionRow key={t.id} transaction={t} onSelect={setSelected} showDate />
            ))}
          </ul>
        )}
        <p className="list-foot text-2 small">
          <span>
            {summary && `In the last ${summary.days} days you received ${formatMoney(summary.moneyIn, summary.currency)} and paid out ${formatMoney(summary.moneyOut, summary.currency)}. `}
            <a className="link" href="#/statement">Full statement</a>
          </span>
        </p>
      </section>

      <TransactionDialog transaction={selected} onClose={() => setSelected(null)} />
    </div>
  );
}
