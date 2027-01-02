import { Inbox, TriangleAlert } from 'lucide-react';
import { useEffect, useState, type ReactNode } from 'react';
import { api, ApiError, type StatementEntry, type Transaction, type Wallet, type WalletSpending, type WalletSummary } from '../../api';
import { balanceQuip, displayName, limitOf, recentRecipients } from '../../activity';
import { peopleToPay } from '../../guest';
import { useCursorList } from '../../hooks';
import { formatNumber, formatShortDate, minus, shortMoney } from '../../money';
import { useSession, type Route } from '../../session';
import { lightUp } from '../../theme';
import { CardStack } from '../CardStack';
import { DailyChart } from '../DailyChart';
import { ErrorNotice } from '../ErrorNotice';
import { MoveSheet } from '../MoveSheet';
import { SpendingLimit } from '../SpendingLimit';
import { SpendingRing } from '../SpendingRing';
import { TransactionDialog, TransactionRow } from '../TransactionList';
import { Balance, BrandMark, EmptyState, Face, SkeletonRows } from '../ui';

const ROWS = 5;
const DOTS = '••••';

/** Home: the wallet's four cards, and beside them what belongs to the card in front. The payment sheet opens over it. */
export function HomePage({ route, wallet, summary, walletError, payee, hidden, onToggleHidden, visit }: {
  route: Route;
  wallet: Wallet | null;
  summary: WalletSummary | null;
  walletError: ApiError | null;
  payee: string;
  hidden: boolean;
  onToggleHidden: () => void;
  /** Goes up each time the user comes back to the window, so the lists are read again together with the balance. */
  visit: number;
}) {
  const { session, authed, version, go, pay } = useSession();
  const [front, setFront] = useState(0);
  const [selected, setSelected] = useState<Transaction | null>(null);

  // The same three lists as Activity's "All" and "Transfers" and the statement, so opening those shows them at once.
  const now = version + visit;
  const history = useCursorList((cursor) => authed((token) => api.history(token, cursor)), 'activity:ALL', now);
  const transfers = useCursorList((cursor) => authed((token) => api.history(token, cursor, 'TRANSFER')), 'activity:TRANSFER', now);
  const statement = useCursorList((cursor) => authed((token) => api.statement(token, cursor)), 'statement', now);

  useEffect(() => lightUp(front), [front]);

  // Only read while its card is in front: it adds up every payment of the period. The last answer stays until the next.
  const [spending, setSpending] = useState<WalletSpending | null>(null);
  const [spendingError, setSpendingError] = useState<ApiError | null>(null);
  useEffect(() => {
    if (front !== 2) return;
    let current = true;
    setSpendingError(null);
    authed(api.spending)
      .then((s) => current && setSpending(s))
      .catch((error: unknown) => current && error instanceof ApiError && setSpendingError(error));
    return () => {
      current = false;
    };
  }, [front, now, authed]);
  const spent = { items: spending?.items ?? [], loading: !spending && !spendingError, error: spendingError };

  const currency = wallet?.currency ?? 'INR';
  const money = (amount: string) => (hidden ? DOTS : shortMoney(amount, currency));
  const people = recentRecipients(transfers.items);
  const lastTo = (email: string) => transfers.items.find((t) => t.counterpartyEmail === email && t.direction === 'SENT' && t.status === 'COMPLETED');
  const lastPaid = people[0] && lastTo(people[0]);
  const net = summary && minus(summary.moneyIn, summary.moneyOut);
  const limit = summary && limitOf(summary);

  const cards = [
    {
      title: 'FinCore Cash',
      aside: wallet ? money(wallet.balance) : '',
      body: (
        <>
          <Balance amount={wallet?.balance ?? null} currency={currency} hidden={hidden} onToggleHidden={onToggleHidden} />
          <p className="wallet-foot">
            <span>{wallet && (hidden ? 'our lips are sealed.' : balanceQuip(wallet.balance))}</span>
            <BrandMark />
          </p>
        </>
      ),
    },
    {
      title: 'People',
      aside: people.length > 0 ? `${people.length} recent` : '',
      body: (
        <>
          <div className="friends">
            {people.slice(0, 4).map((email) => (
              <button key={email} type="button" className="friend" title={email} onClick={() => pay(email)}>
                <span className="friend-face" aria-hidden="true">{displayName(email).charAt(0)}</span>
                <span className="friend-name">{displayName(email)}</span>
                <span className="sr">, pay {email}</span>
              </button>
            ))}
          </div>
          <p className="wallet-foot">
            {lastPaid ? `Last paid ${displayName(people[0]!)}, ${money(lastPaid.amount)}` : transfers.loading ? '' : 'nobody paid yet. suspicious.'}
          </p>
        </>
      ),
    },
    {
      title: `Last ${summary?.days ?? 30} days`,
      aside: net ? (hidden ? DOTS : `${Number(net) < 0 ? '−' : '+'}${shortMoney(net.replace('-', ''), currency)}`) : '',
      body: summary && (
        <>
          <dl className="flow">
            <div><dt>Came in</dt><dd>{money(summary.moneyIn)}</dd></div>
            <div><dt>Went out</dt><dd>{money(summary.moneyOut)}</dd></div>
          </dl>
          <DailyChart spending={spending} hidden={hidden} />
        </>
      ),
    },
    {
      title: 'Statement',
      aside: new Intl.DateTimeFormat('en-IN', { month: 'long' }).format(new Date()),
      body: (
        <>
          <ul className="lines">
            {statement.items.slice(0, 3).map((e) => (
              <li key={e.entryId}>
                <span>{formatShortDate(e.createdAt)}, money {e.direction === 'DEBIT' ? 'out' : 'in'}</span>
                <span>{hidden ? DOTS : formatNumber(e.balanceAfter)}</span>
              </li>
            ))}
          </ul>
          <p className="wallet-foot">Balance after each payment</p>
        </>
      ),
    },
  ];

  return (
    <div className="home">
      <CardStack cards={cards} front={front} onPick={setFront} />

      <div className="pane" key={front}>
        {front === 0 && (
          <>
            <div className="actions">
              <button type="button" className="button button-primary" onClick={() => go('send')}>Send money</button>
              <button type="button" className="button button-secondary" onClick={() => go('add')}>Add</button>
              <button type="button" className="button button-secondary" onClick={() => go('withdraw')}>Withdraw</button>
            </div>
            <ErrorNotice error={walletError} />
            {limit && limit.state !== 'fine' && (
              <div className="notice" role="status">
                <TriangleAlert size={16} aria-hidden="true" className="notice-icon" />
                <p>
                  {limit.state === 'over' ? 'You are over your limit for this month.' : `You used ${limit.percent}% of your limit for this month.`}{' '}
                  <button type="button" className="link" onClick={() => setFront(2)}>See it</button>
                </p>
              </div>
            )}
            <PaneHead title="Latest payments" link="#/activity" label="All payments" />
            <PaneList list={history} title="Quiet in here" text="Add money, then send it to anyone with a FinCore account.">
              <ul className="tx-list tx-list-new">
                {history.items.slice(0, ROWS).map((t) => (
                  <TransactionRow key={t.id} transaction={t} onSelect={setSelected} showDate hidden={hidden} />
                ))}
              </ul>
            </PaneList>
          </>
        )}

        {front === 1 && (
          <>
            <PaneHead title="Pay someone again" />
            <PaneList list={transfers} empty={people.length === 0} title="Nobody here yet" text="The people you pay appear here, one tap away.">
              <ul className="tx-list">
                {people.map((email) => {
                  const last = lastTo(email);
                  return (
                    <li key={email} className="tx-row">
                      <Face>{displayName(email).charAt(0)}</Face>
                      <span className="tx-text" title={email}>
                        <span className="tx-title">{displayName(email)}</span>
                        {last && <span className="tx-sub">{money(last.amount)}, {last.remarks ?? formatShortDate(last.createdAt)}</span>}
                      </span>
                      <button type="button" className="chip" onClick={() => pay(email)}>Pay<span className="sr"> {email}</span></button>
                    </li>
                  );
                })}
              </ul>
            </PaneList>
            <button type="button" className="button button-secondary" onClick={() => go('send')}>Pay someone new</button>
          </>
        )}

        {front === 2 && (
          <>
            <PaneHead title="Where it went" link="#/activity" label="All payments" />
            <PaneList list={spent} title="Nothing spent" text={`not one rupee in ${summary?.days ?? 30} days. rare.`}>
              {spending && <SpendingRing spending={spending} hidden={hidden} />}
            </PaneList>
            {summary && <SpendingLimit summary={summary} hidden={hidden} />}
          </>
        )}

        {front === 3 && (
          <>
            <PaneHead title="Statement" link="#/statement" label="Full statement" />
            <PaneList list={statement} title="Nothing on the books yet" text="Each completed payment adds a line here.">
              <ul className="tx-list">
                {statement.items.slice(0, ROWS).map((e: StatementEntry) => (
                  <li key={e.entryId} className="tx-row">
                    <span className="tx-text">
                      <span className="tx-title">{e.remarks ?? (e.direction === 'DEBIT' ? 'Money out' : 'Money in')}</span>
                      <span className="tx-sub">
                        {formatShortDate(e.createdAt)}, {e.direction === 'DEBIT' ? '−' : '+'}{money(e.amount)}
                      </span>
                    </span>
                    <span className="amount"><span className="sr">Balance after </span>{money(e.balanceAfter)}</span>
                  </li>
                ))}
              </ul>
            </PaneList>
          </>
        )}
      </div>

      {(route === 'send' || route === 'add' || route === 'withdraw') && (
        <MoveSheet
          key={route}
          mode={route}
          wallet={wallet}
          summary={summary}
          payee={payee}
          people={peopleToPay(people, session.email)}
          hidden={hidden}
          onClose={(paid) => {
            if (paid) setFront(0); // where the balance and the new payment are
            go('home');
          }}
        />
      )}
      <TransactionDialog transaction={selected} onClose={() => setSelected(null)} />
    </div>
  );
}

function PaneHead({ title, link, label }: { title: string; link?: string; label?: string }) {
  return (
    <div className="pane-head">
      <h2>{title}</h2>
      {link && <a className="link" href={link}>{label}</a>}
    </div>
  );
}

/** A panel around a list: placeholder rows on the first load, then the error, the empty text or the list. */
function PaneList<T>({ list, empty = list.items.length === 0, title, text, children }: {
  list: { items: T[]; loading: boolean; error: ApiError | null };
  empty?: boolean;
  title: string;
  text: string;
  children: ReactNode;
}) {
  const waiting = list.loading && list.items.length === 0;
  return (
    <section className="panel">
      <ErrorNotice error={list.error} />
      {waiting ? <SkeletonRows rows={4} /> : !empty ? children : !list.error && <EmptyState icon={Inbox} title={title} text={text} />}
    </section>
  );
}
