import { useCallback, useEffect, useRef, useState } from 'react';
import { api, ApiError, type TokenResponse } from './api';
import { AuthScreen } from './components/AuthScreen';
import { Ambient } from './components/Look';
import { Shell } from './components/Shell';
import { type Session, type SessionTools } from './session';

const ended = (error: unknown): error is ApiError => error instanceof ApiError && error.status === 401;
const ENDED = 'Your session ended. Please sign in again.';
const someoneElse = () => new ApiError(401, 'SOMEONE_ELSE', 'Someone else signed in on this browser. Please sign in again.');

/**
 * The access token lives in memory only, never in storage a script could read. What keeps the user signed in over a
 * reload is a cookie no script can see: the server trades it for the next access token (decision 0058).
 */
export function App() {
  const [session, setSession] = useState<Session | null>(); // undefined: still asking the server who is signed in
  const [notice, setNotice] = useState<string | null>(null);
  const access = useRef({ token: '', email: '', until: 0 });
  const renewing = useRef<Promise<string> | null>(null);

  const accept = useCallback((next: TokenResponse) => {
    // A few seconds early, so a request is never sent with a token about to expire in flight.
    access.current = { token: next.accessToken, email: next.email, until: Date.now() + (next.expiresInSeconds - 5) * 1000 };
    return next.accessToken;
  }, []);

  /** The next access token. Calls that need one at the same moment share the one request. */
  const renew = useCallback(() => {
    renewing.current ??= api.refresh()
      .then((next) => {
        if (!next) throw new ApiError(401, 'UNAUTHENTICATED', ENDED);
        if (access.current.email && access.current.email !== next.email) throw someoneElse(); // in another tab
        return accept(next);
      })
      .finally(() => {
        renewing.current = null;
      });
    return renewing.current;
  }, [accept]);

  const leave = useCallback((reason: string | null) => {
    access.current = { token: '', email: '', until: 0 };
    setSession(null);
    setNotice(reason);
    // The next person to sign in starts on the home page, not on whatever page this session ended.
    window.history.replaceState(null, '', window.location.pathname);
  }, []);

  const authed = useCallback<SessionTools['authed']>(async (call) => {
    const who = access.current.email;
    try {
      const token = Date.now() < access.current.until ? access.current.token : await renew();
      try {
        return await call(token);
      } catch (error) {
        if (!ended(error)) throw error;
        const next = await renew();
        if (access.current.email !== who) throw someoneElse(); // what was started here must not happen in their wallet
        return await call(next); // the first try was refused as signed out, so nothing happened: safe to ask again
      }
    } catch (error) {
      if (ended(error) && access.current.email === who) leave(error.code === 'SOMEONE_ELSE' ? error.message : ENDED);
      throw error;
    }
  }, [renew, leave]);

  useEffect(() => {
    renew().then(
      () => setSession({ email: access.current.email }),
      () => setSession(null),
    );
  }, [renew]);

  function signedIn(token: TokenResponse) {
    accept(token);
    setNotice(null);
    setSession({ email: token.email });
  }

  function signOut() {
    leave(null);
    api.logout().catch(() =>
      setNotice('The server could not be reached, so this browser may still be signed in. Reload the page and sign out again.'));
  }

  return (
    <>
      <Ambient />
      {session && <Shell session={session} authed={authed} onSignOut={signOut} />}
      {session === null && <AuthScreen onSignedIn={signedIn} notice={notice} />}
    </>
  );
}
