import { useCallback, useEffect, useState } from 'react';
import { type TokenResponse } from './api';
import { AuthScreen } from './components/AuthScreen';
import { Shell } from './components/Shell';
import { type Session } from './session';

/**
 * The access token is kept in memory only, never in localStorage or a cookie: a script injected into the page could
 * read storage, and the API has no refresh token yet. The price is that a reload signs the user out.
 */
export function App() {
  const [session, setSession] = useState<Session | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const signOut = useCallback((reason?: string) => {
    setSession(null);
    setNotice(reason ?? null);
    // The next person to sign in starts on the home page, not on whatever page this session ended.
    window.history.replaceState(null, '', window.location.pathname);
  }, []);

  // The server stops accepting the token when it expires; sign out at that moment rather than on the next failure.
  useEffect(() => {
    if (!session) return;
    const timer = setTimeout(
      () => signOut('Your session ended after 15 minutes. Please sign in again.'),
      Math.max(0, session.expiresAt - Date.now()),
    );
    return () => clearTimeout(timer);
  }, [session, signOut]);

  function signedIn(email: string, token: TokenResponse) {
    // A few seconds early, so a request is never sent with a token about to expire in flight.
    const expiresAt = Date.now() + Math.max(0, token.expiresInSeconds - 5) * 1000;
    setNotice(null);
    setSession({ email, token: token.accessToken, expiresAt });
  }

  return session ? <Shell session={session} onSignOut={signOut} /> : <AuthScreen onSignedIn={signedIn} notice={notice} />;
}
