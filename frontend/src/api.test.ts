import { describe, expect, it, vi } from 'vitest';
import { ApiError, request, withQuery, withRemarks } from './api';

function respond(status: number, body: unknown, headers: Record<string, string> = {}): typeof fetch {
  return vi.fn(async () => new Response(body === null ? null : JSON.stringify(body), { status, headers })) as unknown as typeof fetch;
}

async function failure(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise;
  } catch (error) {
    if (error instanceof ApiError) return error;
    throw error;
  }
  throw new Error('expected the call to fail');
}

describe('request', () => {
  it('returns the parsed body on success', async () => {
    const fetchImpl = respond(200, { walletId: 7, currency: 'INR', balance: '250.00' });
    await expect(request('/api/v1/wallet', { token: 't' }, fetchImpl)).resolves.toEqual({
      walletId: 7,
      currency: 'INR',
      balance: '250.00',
    });
  });

  it('sends the token, the idempotency key and a JSON body as a POST', async () => {
    const fetchImpl = respond(200, {});
    await request('/api/v1/transfers', { token: 'abc', body: { amount: '1.00' }, idempotencyKey: 'key-1' }, fetchImpl);

    const [path, init] = vi.mocked(fetchImpl).mock.calls[0]!;
    expect(path).toBe('/api/v1/transfers');
    expect(init?.method).toBe('POST');
    expect(init?.body).toBe('{"amount":"1.00"}');
    expect(init?.headers).toMatchObject({
      Authorization: 'Bearer abc',
      'Idempotency-Key': 'key-1',
      'Content-Type': 'application/json',
    });
  });

  it('a GET carries no body and no content type', async () => {
    const fetchImpl = respond(200, {});
    await request('/api/v1/wallet', {}, fetchImpl);
    const init = vi.mocked(fetchImpl).mock.calls[0]![1]!;
    expect(init.method).toBe('GET');
    expect(init.body).toBeUndefined();
    expect(init.headers).not.toHaveProperty('Content-Type');
  });

  it("turns the server's error shape into an ApiError with every field", async () => {
    const error = await failure(
      request('/x', {}, respond(422, {
        code: 'INSUFFICIENT_BALANCE',
        message: 'The wallet balance is lower than the requested amount.',
        details: [],
        requestId: 'req-1',
      })),
    );
    expect(error.status).toBe(422);
    expect(error.code).toBe('INSUFFICIENT_BALANCE');
    expect(error.message).toBe('The wallet balance is lower than the requested amount.');
    expect(error.requestId).toBe('req-1');
    expect(error.retryable).toBe(false);
  });

  it('reads Retry-After on a 429, and a 429 may be retried with the same key', async () => {
    const error = await failure(
      request('/x', {}, respond(429, { code: 'TOO_MANY_REQUESTS', message: 'Slow down.' }, { 'Retry-After': '12' })),
    );
    expect(error.retryAfterSeconds).toBe(12);
    expect(error.retryable).toBe(true);
  });

  it('a body that is not our error shape still becomes a clear error, with the id from the header', async () => {
    const error = await failure(request('/x', {}, respond(502, null, { 'X-Request-Id': 'gw-9' })));
    expect(error.code).toBe('HTTP_502');
    expect(error.requestId).toBe('gw-9');
    expect(error.retryable).toBe(true);
  });

  it('a network failure is status 0 and retryable', async () => {
    const fetchImpl = vi.fn(async () => {
      throw new TypeError('Failed to fetch');
    }) as unknown as typeof fetch;
    const error = await failure(request('/x', {}, fetchImpl));
    expect(error.status).toBe(0);
    expect(error.code).toBe('NETWORK');
    expect(error.retryable).toBe(true);
  });
});

describe('the calls that are not a plain GET or POST', () => {
  it('a refresh posts nothing, and 204 means nobody is signed in', async () => {
    const fetchImpl = vi.fn(async () => new Response(null, { status: 204 })) as unknown as typeof fetch;
    await expect(request('/api/v1/auth/refresh', { method: 'POST' }, fetchImpl)).resolves.toBeNull();
    expect(vi.mocked(fetchImpl).mock.calls[0]![1]).toMatchObject({ method: 'POST', body: undefined });
  });
});

describe('withQuery', () => {
  it('leaves out empty values and encodes the rest', () => {
    expect(withQuery('/a', { size: 20, cursor: null, type: undefined })).toBe('/a?size=20');
    expect(withQuery('/a', { cursor: 'MTA6Mw==', type: 'DEPOSIT' })).toBe('/a?cursor=MTA6Mw%3D%3D&type=DEPOSIT');
    expect(withQuery('/a', {})).toBe('/a');
  });
});

describe('withRemarks', () => {
  it('adds a trimmed note, and adds nothing for an empty or missing one', () => {
    expect(withRemarks({ amount: '5' }, '  rent  ')).toEqual({ amount: '5', remarks: 'rent' });
    expect(withRemarks({ amount: '5' }, '   ')).toEqual({ amount: '5' });
    expect(withRemarks({ amount: '5' })).toEqual({ amount: '5' });
  });
});
