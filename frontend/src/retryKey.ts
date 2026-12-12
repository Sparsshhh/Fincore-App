// The Idempotency-Key of the payment the user is retrying survives leaving the page (decision 0045). It is kept in
// sessionStorage, which belongs to this one tab and is gone when the tab closes; it is not a secret, only a label for
// one request. It is stored with a description of the request, so a key is reused only for the same payment.

export interface KeyStore {
  getItem(name: string): string | null;
  setItem(name: string, value: string): void;
  removeItem(name: string): void;
}

const NAME = 'fincore.retry-key';

/** The stored key if it belongs to exactly this request, otherwise a new one, which is stored in place of any other. */
export function keyFor(store: KeyStore, scope: string, make: () => string): string {
  try {
    const saved = JSON.parse(store.getItem(NAME) ?? 'null') as { scope?: string; key?: string } | null;
    if (saved && saved.scope === scope && typeof saved.key === 'string') return saved.key;
  } catch {
    // unreadable storage or a damaged value: start with a new key
  }
  const key = make();
  try {
    store.setItem(NAME, JSON.stringify({ scope, key }));
  } catch {
    // storage full or blocked: the key still works for this attempt, it just is not remembered
  }
  return key;
}

/** Once the server has given a definite answer, the next payment needs a new key. */
export function forgetKey(store: KeyStore): void {
  try {
    store.removeItem(NAME);
  } catch {
    // nothing stored, nothing to forget
  }
}
