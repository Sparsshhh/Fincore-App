import { createContext, useContext } from 'react';
import type { CursorPage, Transaction } from './api';

export interface Session {
  email: string;
}

/** What every signed-in page needs, without passing it down through each component. */
export interface SessionTools {
  session: Session;
  /** Makes a call with the access token, getting a new one first when it ran out. It may run the call twice. */
  authed: <T>(call: (token: string) => Promise<T>) => Promise<T>;
  /** The first page of every list opened so far, shown at once on the next visit while it is read again. Never stored. */
  pages: Map<string, CursorPage<unknown>>;
  /**
   * Tells the app to read the balance, the summary and the lists again. A payment the server confirmed is passed along
   * and tops the remembered lists at once; a refused one moved nothing, so what is on screen is still right.
   */
  moved: (confirmed?: Transaction) => void;
  /** Bumped by `moved`; lists and cards that depend on the wallet re-read when it changes. */
  version: number;
  go: (route: Route) => void;
  /** Opens Send money with this address already filled in. */
  pay: (email: string) => void;
}

export type Route = 'home' | 'send' | 'add' | 'withdraw' | 'activity' | 'statement';

export const ROUTES: Route[] = ['home', 'send', 'add', 'withdraw', 'activity', 'statement'];

export const SessionContext = createContext<SessionTools | null>(null);

export function useSession(): SessionTools {
  const tools = useContext(SessionContext);
  if (!tools) throw new Error('useSession must be used inside the signed-in app');
  return tools;
}
