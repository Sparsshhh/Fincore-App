import { useEffect, useState, type FormEvent } from 'react';
import { api, ApiError, type TokenResponse } from '../api';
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

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const address = email.trim();
      if (registering) {
        await api.register(address, password);
        setMode('login'); // the account exists now: if signing in fails, a retry must sign in, not register again
      }
      onSignedIn(await api.login(address, password));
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
