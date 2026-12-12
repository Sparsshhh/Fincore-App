import { describe, expect, it } from 'vitest';
import { forgetKey, keyFor, type KeyStore } from './retryKey';

function memory(): KeyStore {
  const data = new Map<string, string>();
  return { getItem: (n) => data.get(n) ?? null, setItem: (n, v) => void data.set(n, v), removeItem: (n) => void data.delete(n) };
}

describe('retry key', () => {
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
    forgetKey(store);
    expect(keyFor(store, 'a|send|bob|60|', make)).toBe('key-3');
  });

  it('still works when the stored value is damaged or storage throws', () => {
    const damaged = memory();
    damaged.setItem('fincore.retry-key', '{not json');
    expect(keyFor(damaged, 's', () => 'fresh')).toBe('fresh');
    const broken: KeyStore = { getItem: () => { throw new Error('blocked'); }, setItem: () => { throw new Error('blocked'); }, removeItem: () => { throw new Error('blocked'); } };
    expect(keyFor(broken, 's', () => 'k')).toBe('k');
    expect(() => forgetKey(broken)).not.toThrow();
  });
});
