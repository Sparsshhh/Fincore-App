import { describe, expect, it } from 'vitest';
import { ApiError } from './api';
import { forgetKey, hasKey, keepsKey, keyFor, scopeOf, type KeyStore } from './retryKey';

function memory(): KeyStore {
  const data = new Map<string, string>();
  return { getItem: (n) => data.get(n) ?? null, setItem: (n, v) => void data.set(n, v) };
}

describe('retry key', () => {
  it('is kept while the payment may have happened or may be retried, and dropped after a clear refusal', () => {
    const kept = (status: number) => keepsKey(new ApiError(status, 'X', 'x'));
    expect([0, 401, 429, 500, 503].filter(kept)).toEqual([0, 401, 429, 500, 503]);
    expect([400, 403, 404, 409, 422].filter(kept)).toEqual([]);
  });

  it('gives the same key for the same payment, even from a later visit to the page', () => {
    const store = memory();
    let n = 0;
    const make = () => `key-${++n}`;
    expect(keyFor(store, 'a|send|bob|50|', make)).toBe('key-1');
    expect(keyFor(store, 'a|send|bob|50|', make)).toBe('key-1');
  });

  it('gives a new key for a different payment, and after the old one is forgotten', () => {
    const store = memory();
    let n = 0;
    const make = () => `key-${++n}`;
    keyFor(store, 'a|send|bob|50|', make);
    expect(keyFor(store, 'a|send|bob|60|', make)).toBe('key-2');
    forgetKey(store, 'a|send|bob|60|');
    expect(keyFor(store, 'a|send|bob|60|', make)).toBe('key-3');
  });

  it('keeps the key of a lost payment while another one is made and answered', () => {
    const store = memory();
    let n = 0;
    const make = () => `key-${++n}`;
    keyFor(store, 'bob', make); // the reply is lost
    keyFor(store, 'alice', make);
    forgetKey(store, 'alice'); // answered
    expect(keyFor(store, 'bob', make)).toBe('key-1');
  });

  it('knows a retry from a first try', () => {
    const store = memory();
    expect(hasKey(store, 'bob')).toBe(false);
    keyFor(store, 'bob', () => 'k');
    expect(hasKey(store, 'bob')).toBe(true);
    forgetKey(store, 'bob');
    expect(hasKey(store, 'bob')).toBe(false);
  });

  it('sees the same payment however the amount is typed, and ignores a left-over receiver unless money is sent', () => {
    expect(scopeOf('a@x.com', 'add', 'bob@x.com', '500.00', ' rent ')).toBe(scopeOf('a@x.com', 'add', '', '500', 'rent'));
    expect(scopeOf('a@x.com', 'send', 'Bob@x.com', '500', '')).not.toBe(scopeOf('a@x.com', 'send', 'alice@x.com', '500', ''));
    expect(scopeOf('a@x.com', 'add', '', '500', '')).not.toBe(scopeOf('a@x.com', 'add', '', '500.50', ''));
  });

  it('still works when the stored value is damaged or storage throws', () => {
    const damaged = memory();
    damaged.setItem('fincore.retry-keys', '{not json');
    expect(keyFor(damaged, 's', () => 'fresh')).toBe('fresh');
    const broken: KeyStore = { getItem: () => { throw new Error('blocked'); }, setItem: () => { throw new Error('blocked'); } };
    expect(keyFor(broken, 's', () => 'k')).toBe('k');
    expect(() => forgetKey(broken, 's')).not.toThrow();
  });
});
