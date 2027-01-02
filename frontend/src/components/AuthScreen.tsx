import { useEffect, useState, type FormEvent } from 'react';
import { api, ApiError, type TokenResponse } from '../api';
import { guestAccount } from '../guest';
import { lightUp } from '../theme';
import { ErrorNotice } from './ErrorNotice';
import { LookButtons } from './Look';
import { BrandMark } from './ui';

interface Props {
  onSignedIn: (token: TokenResponse) => void;
  /** Why the user is here again, for example "Your session ended". */
  notice: string | null;
}

/** Sign in, or create an account and sign straight in. */
export function AuthScreen({ onSignedIn, notice }: Props) {
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);

  const registering = mode === 'register';

  useEffect(() => {
    document.title = `${registering ? 'Create your account' : 'Sign in'} – FinCore`;
  }, [registering]);

  useEffect(() => lightUp(0), []);

  function submit(event: FormEvent) {
    event.preventDefault();
    void enter(email.trim(), password, registering);
  }

  function enterAsGuest() {
    const guest = guestAccount();
    void enter(guest.email, guest.password, true);
  }

  async function enter(address: string, secret: string, isNew: boolean) {
    setBusy(true);
    setError(null);
    try {
      if (isNew) {
        await api.register(address, secret);
        setMode('login'); // the account exists now: if signing in fails, a retry must sign in, not register again
      }
      onSignedIn(await api.login(address, secret));
    } catch (caught) {
      setError(caught instanceof ApiError ? caught : new ApiError(0, 'UNKNOWN', String(caught)));
      setBusy(false);
    }
  }

  function switchMode() {
    setMode(registering ? 'login' : 'register');
    setError(null);
  }

  return (
    <main className="auth">
      <div className="auth-look">
        <LookButtons />
      </div>
      <div className="auth-stack">
        <div className="auth-card" data-card="1" aria-hidden="true" />
        <div className="auth-card" data-card="2" aria-hidden="true" />
        <div className="auth-card" data-card="0">
          FinCore
          <BrandMark />
        </div>
        <div className="auth-panel">
          <h1>{registering ? 'Create your account' : 'Sign in'}</h1>
          <p className="text-2">
            {registering ? 'One account, one wallet in rupees. It takes a few seconds.' : 'Every payment is written twice, once out and once in.'}
          </p>

          {notice && !error && (
            <div className="notice" role="status">
              {notice}
            </div>
          )}

          {registering && (
            <p className="notice">This is a demo with no real money. Please don’t use a real password. Accounts are deleted regularly.</p>
          )}

          <form onSubmit={submit} className="auth-form">
            <div className="field">
              <label htmlFor="email">Email</label>
              <input
                id="email"
                type="email"
                autoComplete="email"
                required
                maxLength={255}
                placeholder="name@example.com"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
              />
            </div>
            <div className="field">
              <label htmlFor="password">Password</label>
              <input
                id="password"
                type="password"
                autoComplete={registering ? 'new-password' : 'current-password'}
                required
                minLength={registering ? 8 : undefined}
                maxLength={72}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
              />
              {registering && <small className="text-2">At least 8 characters.</small>}
            </div>
            <ErrorNotice error={error} />
            <button type="submit" className="button button-primary button-block" disabled={busy}>
              {busy ? 'Please wait…' : registering ? 'Create account' : 'Sign in'}
            </button>
          </form>

          <button type="button" className="button button-secondary button-block" disabled={busy} onClick={enterAsGuest}>
            Try it as a guest
          </button>
          <p className="text-2 small">No email, no real money. Gone when you sign out.</p>

          <p className="auth-switch text-2">
            {registering ? 'Already have an account?' : 'New to FinCore?'}{' '}
            <button type="button" className="link" onClick={switchMode}>
              {registering ? 'Sign in' : 'Create an account'}
            </button>
          </p>
        </div>
      </div>
    </main>
  );
}
