import { ChevronLeft } from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { api, ApiError, type CursorPage, type Transaction, type Wallet, type WalletSummary } from '../api';
import { displayName, greeting } from '../activity';
import { useHashRoute } from '../hooks';
import { SessionContext, type Route, type Session, type SessionTools } from '../session';
import { LookButtons } from './Look';
import { ActivityPage } from './pages/ActivityPage';
import { HomePage } from './pages/HomePage';
import { StatementPage } from './pages/StatementPage';

const TITLES: Record<Route, string> = {
  home: 'Wallet',
  send: 'Send money',
  add: 'Add money',
  withdraw: 'Withdraw',
  activity: 'Activity',
  statement: 'Statement',
};

/** The signed-in app: the top bar and one page, plus the balance and summary. Send, add and withdraw are a sheet over Home. */
export function Shell({ session, authed, onSignOut }: { session: Session; authed: SessionTools['authed']; onSignOut: () => void }) {
  const [route, go] = useHashRoute();
  const [version, setVersion] = useState(0);
  const [seen, setSeen] = useState(0);
  const [wallet, setWallet] = useState<Wallet | null>(null);
  const [summary, setSummary] = useState<WalletSummary | null>(null);
  const [walletError, setWalletError] = useState<ApiError | null>(null);
  const [hidden, setHidden] = useState(false);
  const [payee, setPayee] = useState('');
  const [pages] = useState(() => new Map<string, CursorPage<unknown>>());

  useEffect(() => {
    document.title = `${TITLES[route]} – FinCore`;
  }, [route]);

  const page = route === 'activity' || route === 'statement' ? route : 'home';
  useEffect(() => {
    window.scrollTo(0, 0); // every page starts at its top; a sheet leaves the page where it is
  }, [page]);

  // A friend picked for paying is used once: leaving the send page forgets them.
  useEffect(() => {
    if (route !== 'send') setPayee('');
  }, [route]);

  const pay = useCallback(
    (email: string) => {
      setPayee(email);
      go('send');
    },
    [go],
  );

  // Money can arrive from someone else at any time, so the wallet is read again when the user comes back.
  const lastSeen = useRef(0);
  useEffect(() => {
    const back = () => {
      if (document.visibilityState !== 'visible' || Date.now() - lastSeen.current < 1000) return; // both events come at once
      lastSeen.current = Date.now();
      setSeen((s) => s + 1);
    };
    document.addEventListener('visibilitychange', back);
    window.addEventListener('focus', back);
    return () => {
      document.removeEventListener('visibilitychange', back);
      window.removeEventListener('focus', back);
    };
  }, []);

  // The balance and the 30-day summary: after money moved, on every page change, and on coming back to the window.
  useEffect(() => {
    let current = true;
    setWalletError(null);
    Promise.all([authed(api.wallet), authed(api.summary)])
      .then(([w, s]) => {
        if (!current) return;
        setWallet(w);
        setSummary(s);
      })
      .catch((error: unknown) => current && error instanceof ApiError && setWalletError(error));
    return () => {
      current = false;
    };
  }, [version, route, seen, authed]);

  const tools = useMemo<SessionTools>(
    () => ({
      session,
      authed,
      pages,
      moved: (confirmed?: Transaction) => {
        if (confirmed) {
          // A list without the payment just made would look as if it had not happened.
          const lists = ['activity:ALL', `activity:${confirmed.type}`].map((name) => [name, pages.get(name) as CursorPage<Transaction> | undefined] as const);
          pages.clear();
          for (const [name, known] of lists) {
            if (known) pages.set(name, { ...known, content: [confirmed, ...known.content.filter((t) => t.id !== confirmed.id)] });
          }
        }
        setVersion((v) => v + 1);
      },
      version,
      go,
      pay,
    }),
    [session, authed, pages, version, go, pay],
  );

  const name = displayName(session.email);

  return (
    <SessionContext.Provider value={tools}>
      <div className="shell">
        <header className="top">
          {page !== 'home' && (
            <a className="round" href="#/" aria-label="Back to wallet" title="Back to wallet">
              <ChevronLeft size={20} aria-hidden="true" />
            </a>
          )}
          <h1>{TITLES[page]}</h1>
          {page === 'home' && <p className="greet text-2 small">{greeting(new Date().getHours())}, {name}</p>}
          <LookButtons />
          <button type="button" className="round" popoverTarget="account" aria-label="Your account" title="Your account">{name.charAt(0)}</button>
        </header>
        <div id="account" className="menu" popover="auto">
          <p className="tx-title">{name}</p>
          <p className="tx-sub">{session.email}</p>
          <p className="tx-sub">This browser stays signed in for 7 days</p>
          <button type="button" className="button button-secondary" onClick={onSignOut}>Sign out</button>
        </div>
        <main>
          {page === 'home' && (
            <HomePage
              route={route}
              wallet={wallet}
              summary={summary}
              walletError={walletError}
              payee={payee}
              hidden={hidden}
              onToggleHidden={() => setHidden((h) => !h)}
              visit={seen}
            />
          )}
          {page === 'activity' && <ActivityPage />}
          {page === 'statement' && <StatementPage currency={wallet?.currency ?? 'INR'} />}
        </main>
      </div>
    </SessionContext.Provider>
  );
}
