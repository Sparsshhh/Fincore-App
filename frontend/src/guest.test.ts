import { describe, expect, it } from 'vitest';
import { guestAccount, peopleToPay } from './guest';

describe('guest accounts', () => {
  it('makes a new address the server accepts, and a password no two guests share', () => {
    const [a, b] = [guestAccount(), guestAccount()];
    expect(a.email).toMatch(/^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/); // the rule in RegisterRequest.java
    expect(a.email).not.toBe(b.email);
    expect(a.password).not.toBe(b.password);
    expect(a.password.length).toBeGreaterThanOrEqual(8);
  });

  it('offers a guest the ready-made people after the ones already paid, each once', () => {
    expect(peopleToPay(['meera@demo.example', 'bob@example.com'], 'guest-1@demo.example')).toEqual([
      'meera@demo.example', 'bob@example.com', 'asha@demo.example', 'kabir@demo.example',
    ]);
  });

  it('offers everyone else only the people they paid', () => {
    expect(peopleToPay([], 'ann@example.com')).toEqual([]);
  });
});
