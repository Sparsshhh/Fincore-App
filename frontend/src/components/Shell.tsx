import { ArrowDownLeft, ArrowUpRight, FileText, House, List, LogOut, Plus, type LucideIcon } from 'lucide-react';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { api, ApiError, type Wallet, type WalletSummary } from '../api';
import { displayName } from '../activity';
import { useHashRoute } from '../hooks';
import { SessionContext, type Route, type Session, type SessionTools } from '../session';
import { BrandMark } from './ui';
import { ActivityPage } from './pages/ActivityPage';
import { HomePage } from './pages/HomePage';
import { MovePage } from './pages/MovePage';
import { StatementPage } from './pages/StatementPage';

const NAV: { route: Route; label: string; short: string; icon: LucideIcon; mobile: boolean }[] = [
  { route: 'home', label: 'Home', short: 'Home', icon: House, mobile: true },
  { route: 'send', label: 'Send money', short: 'Send', icon: ArrowUpRight, mobile: true },
  { route: 'add', label: 'Add money', short: 'Add', icon: Plus, mobile: true },
  { route: 'withdraw', label: 'Withdraw', short: 'Withdraw', icon: ArrowDownLeft, mobile: false },
  { route: 'activity', label: 'Activity', short: 'Activity', icon: List, mobile: true },
  { route: 'statement', label: 'Statement', short: 'Statement', icon: FileText, mobile: true },
];

/** The signed-in app: navigation around one page, plus the balance and summary that several pages show. */
export function Shell({ session, onSignOut }: { session: Session; onSignOut: (notice?: string) => void }) {
  const [route, go] = useHashRoute();
  const [version, setVersion] = useState(0);
  const [seen, setSeen] = useState(0);
  const [wallet, setWallet] = useState<Wallet | null>(null);
  const [summary, setSummary] = useState<WalletSummary | null>(null);
  const [walletError, setWalletError] = useState<ApiError | null>(null);
  const [hidden, setHidden] = useState(false);
  const [payee, setPayee] = useState('');
  const { token } = session;

  useEffect(() => {
    document.title = `${NAV.find((entry) => entry.route === route)?.label} – FinCore`;
    window.scrollTo(0, 0); // every page starts at its top, also the first one after a scrolled sign-in page
  }, [route]);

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

  const authed = useCallback(
    <T,>(call: Promise<T>): Promise<T> =>
      call.catch((error: unknown) => {
        if (error instanceof ApiError && error.status === 401) onSignOut('Your session ended. Please sign in again.');
        throw error;
      }),
    [onSignOut],
  );

  // Money can arrive from someone else at any time, so the wallet is read again when the user comes back.
  useEffect(() => {
    const back = () => document.visibilityState === 'visible' && setSeen((s) => s + 1);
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
    Promise.all([authed(api.wallet(token)), authed(api.summary(token))])
      .then(([w, s]) => {
        if (!current) return;
        setWallet(w);
        setSummary(s);
      })
      .catch((error: unknown) => current && error instanceof ApiError && setWalletError(error));
    return () => {
      current = false;
    };
  }, [token, version, route, seen, authed]);

  const tools = useMemo<SessionTools>(
    () => ({ session, authed, moved: () => setVersion((v) => v + 1), version, go, pay, signOut: onSignOut }),
    [session, authed, version, go, pay, onSignOut],
  );

  const name = displayName(session.email);
  const until = new Date(session.expiresAt).toLocaleTimeString('en-IN', { hour: 'numeric', minute: '2-digit' });

  return (
    <SessionContext.Provider value={tools}>
      <div className="shell">
        <aside className="sidebar" aria-label="Main">
          <div className="brand">
            <BrandMark />
            FinCore
          </div>
          <nav className="side-nav">
            {NAV.map(({ route: r, label, icon: Icon }) => (
              <a key={r} href={r === 'home' ? '#/' : `#/${r}`} className="side-link" aria-current={r === route ? 'page' : undefined}>
                <Icon size={18} strokeWidth={1.75} aria-hidden="true" />
                {label}
              </a>
            ))}
          </nav>
          <div className="side-foot">
            <div className="account">
              <span className="avatar" aria-hidden="true">{name.charAt(0)}</span>
              <span className="account-text">
                <span className="account-name">{name}</span>
                <span className="account-email" title={session.email}>{session.email}</span>
              </span>
            </div>
            <button type="button" className="side-link side-signout" onClick={() => onSignOut()}>
              <LogOut size={18} strokeWidth={1.75} aria-hidden="true" />
              Sign out
            </button>
            <p className="session-note">Session ends at {until}</p>
          </div>
        </aside>

        <header className="mobile-bar">
          <div className="brand">
            <BrandMark />
            FinCore
          </div>
          <button type="button" className="icon-button" aria-label="Sign out" onClick={() => onSignOut()}>
            <LogOut size={18} strokeWidth={1.75} />
          </button>
        </header>

        <main className="main">
          {route === 'home' && <HomePage wallet={wallet} summary={summary} walletError={walletError} hidden={hidden} onToggleHidden={() => setHidden((h) => !h)} />}
          {(route === 'send' || route === 'add' || route === 'withdraw') && <MovePage key={route} mode={route} wallet={wallet} payee={payee} />}
          {route === 'activity' && <ActivityPage />}
          {route === 'statement' && <StatementPage currency={wallet?.currency ?? 'INR'} />}
        </main>

        <nav className="bottom-nav" aria-label="Main">
          {NAV.filter((n) => n.mobile).map(({ route: r, short, icon: Icon }) => (
            <a key={r} href={r === 'home' ? '#/' : `#/${r}`} className="bottom-link" aria-current={r === route ? 'page' : undefined}>
              <Icon size={20} strokeWidth={1.75} aria-hidden="true" />
              {short}
            </a>
          ))}
        </nav>
      </div>
    </SessionContext.Provider>
  );
}
