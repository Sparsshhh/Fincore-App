import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, newIdempotencyKey, type CursorPage } from './api';
import { forgetKey, hasKey, keyFor } from './retryKey';
import { ROUTES, useSession, type Route } from './session';

/**
 * The page is in the URL hash (#/send), so the browser's back and forward buttons work and a link can open a page.
 * An unknown hash means the home page.
 */
export function useHashRoute(): [Route, (route: Route) => void] {
  const read = (): Route => {
    const name = window.location.hash.replace(/^#\/?/, '');
    return (ROUTES as string[]).includes(name) ? (name as Route) : 'home';
  };
  const [route, setRoute] = useState<Route>(read);

  useEffect(() => {
    const changed = () => setRoute(read());
    window.addEventListener('hashchange', changed);
    return () => window.removeEventListener('hashchange', changed);
  }, []);

  const go = useCallback((next: Route) => {
    const hash = next === 'home' ? '#/' : `#/${next}`;
    if (window.location.hash !== hash) window.location.hash = hash;
    else setRoute(next);
  }, []);

  return [route, go];
}

export interface CursorList<T> {
  items: T[];
  hasMore: boolean;
  loading: boolean;
  error: ApiError | null;
  loadMore: () => void;
  reload: () => void;
}

/**
 * A newest-first list read page by page with the server's cursor (statement and history share it).
 * `load(cursor)` fetches one page; changing `name` (which list, with its filter) or `version` starts over. A list seen
 * before in this session is shown at once from its remembered first page, and replaced when the server answers.
 * A response that arrives after the list was restarted is ignored, so a slow old page can never overwrite a new one.
 */
export function useCursorList<T>(load: (cursor: string | null) => Promise<CursorPage<T>>, name: string, version: number): CursorList<T> {
  const { pages } = useSession();
  const seen = () => pages.get(name) as CursorPage<T> | undefined;
  const [items, setItems] = useState<T[]>(() => seen()?.content ?? []);
  const [nextCursor, setNextCursor] = useState<string | null>(() => seen()?.nextCursor ?? null);
  const [loading, setLoading] = useState(true); // the first page is asked for as soon as the list is on screen
  const [error, setError] = useState<ApiError | null>(null);
  const generation = useRef(0);
  const loadRef = useRef(load);
  loadRef.current = load;

  const fetchPage = useCallback((cursor: string | null, append: boolean) => {
    const mine = append ? generation.current : ++generation.current;
    setLoading(true);
    setError(null);
    loadRef.current(cursor)
      .then((page) => {
        if (mine !== generation.current) return;
        if (!append) pages.set(name, page);
        setItems((previous) => (append ? [...previous, ...page.content] : page.content));
        setNextCursor(page.nextCursor);
      })
      .catch((caught: unknown) => {
        if (mine !== generation.current) return;
        setError(caught instanceof ApiError ? caught : new ApiError(0, 'UNKNOWN', String(caught)));
      })
      .finally(() => {
        if (mine === generation.current) setLoading(false);
      });
  }, [name, pages]);

  useEffect(() => {
    const known = seen();
    setItems(known?.content ?? []);
    setNextCursor(known?.nextCursor ?? null);
    fetchPage(null, false);
  }, [version, fetchPage]);

  return {
    items,
    hasMore: nextCursor !== null,
    loading,
    error,
    loadMore: () => {
      if (nextCursor !== null && !loading) fetchPage(nextCursor, true);
    },
    reload: () => fetchPage(null, false),
  };
}

/**
 * The Idempotency-Key for one money movement the user is about to make.
 * The same key is reused when the user retries after a network failure, a 5xx or a 429, because the first attempt
 * may have gone through: the server then answers with the stored result instead of moving the money twice.
 * A new key is made once the server has given a definite answer, or when the user changes what they are sending.
 * The key is kept per tab (retryKey.ts), so it also survives leaving the page and coming back to retry.
 */
export function useIdempotencyKey() {
  return {
    /** `scope` describes the payment (who, what, how much, which note); the same scope gets the same key. */
    current: (scope: string): string => keyFor(sessionStorage, scope, newIdempotencyKey),
    reset: (scope: string): void => forgetKey(sessionStorage, scope),
    stored: (scope: string): boolean => hasKey(sessionStorage, scope),
  };
}
