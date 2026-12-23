// The Idempotency-Keys of payments still waiting for a definite answer survive leaving the page (decision 0045). They are
// kept in sessionStorage, which belongs to this one tab and is gone when the tab closes; they are not secrets, only
// labels. There is one key per payment, so making another payment does not lose the key of one whose reply was lost.

export interface KeyStore {
  getItem(name: string): string | null;
  setItem(name: string, value: string): void;
}

const NAME = 'fincore.retry-keys';

// Keep the key when a retry may still be the same payment: the outcome is unknown (no reply, 429, 5xx), or the
// sign-in expired (401), which says nothing about an earlier attempt. Dropping it then could pay twice.
export function keepsKey(failure: { status: number; retryable: boolean }): boolean {
  return failure.retryable || failure.status === 401;
}

/** What makes two confirms the same payment, however the amount was typed. Only a transfer has a receiver. */
export function scopeOf(email: string, mode: string, receiver: string, amount: string, remarks: string): string {
  const to = mode === 'send' ? receiver.trim().toLowerCase() : '';
  return [email, mode, to, Number(amount).toFixed(2), remarks.trim()].join('|');
}

function read(store: KeyStore): Record<string, string> {
  try {
    const saved: unknown = JSON.parse(store.getItem(NAME) ?? '{}');
    return typeof saved === 'object' && saved !== null ? (saved as Record<string, string>) : {};
  } catch {
    return {}; // unreadable storage or a damaged value: start with a new key
  }
}

function write(store: KeyStore, keys: Record<string, string>): void {
  try {
    store.setItem(NAME, JSON.stringify(keys));
  } catch {
    // storage full or blocked: the key still works for this attempt, it just is not remembered
  }
}

/** Whether an earlier confirm of this payment is still unanswered. Ask before keyFor, which stores a key. */
export function hasKey(store: KeyStore, scope: string): boolean {
  return typeof read(store)[scope] === 'string';
}

/** The stored key of exactly this payment, otherwise a new one, which is stored beside the others. */
export function keyFor(store: KeyStore, scope: string, make: () => string): string {
  const keys = read(store);
  const known = keys[scope];
  if (typeof known === 'string') return known;
  const key = make();
  write(store, { ...keys, [scope]: key });
  return key;
}

/** Once the server has given a definite answer, the same payment made again needs a new key. */
export function forgetKey(store: KeyStore, scope: string): void {
  const keys = read(store);
  delete keys[scope];
  write(store, keys);
}
