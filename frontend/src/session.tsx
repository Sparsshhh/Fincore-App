import { createContext, useContext } from 'react';

export interface Session {
  email: string;
  token: string;
  /** When the access token expires (milliseconds since the epoch). */
  expiresAt: number;
}

/** What every signed-in page needs, without passing it down through each component. */
export interface SessionTools {
  session: Session;
  /** Wraps a call made with the token: a 401 signs the user out with a message. */
  authed: <T>(call: Promise<T>) => Promise<T>;
  /** Tells the app that money moved, so the balance, the summary and the lists are read again. */
  moved: () => void;
  /** Bumped by `moved`; lists and cards that depend on the wallet re-read when it changes. */
  version: number;
  go: (route: Route) => void;
  /** Opens Send money with this address already filled in. */
  pay: (email: string) => void;
  signOut: (notice?: string) => void;
}

export type Route = 'home' | 'send' | 'add' | 'withdraw' | 'activity' | 'statement';

export const ROUTES: Route[] = ['home', 'send', 'add', 'withdraw', 'activity', 'statement'];

export const SessionContext = createContext<SessionTools | null>(null);

export function useSession(): SessionTools {
  const tools = useContext(SessionContext);
  if (!tools) throw new Error('useSession must be used inside the signed-in app');
  return tools;
}
