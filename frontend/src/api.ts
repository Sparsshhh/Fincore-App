// The one place the app talks to the FinCore API. Every call goes through `request`, so headers, error handling and
// the error shape are written once. The shapes below mirror the backend's response records.

export type TransactionType = 'TRANSFER' | 'DEPOSIT' | 'WITHDRAWAL';
export type TransactionStatus = 'PENDING' | 'COMPLETED' | 'FAILED';

export interface TokenResponse {
  accessToken: string;
  tokenType: string;
  expiresInSeconds: number;
  /** Whose token it is: after a reload nothing else says so. */
  email: string;
}

export interface RegisterResponse {
  userId: number;
  email: string;
}

/** Amounts are JSON strings ("250.00"), never numbers, so no precision is lost on the way (decision 0031). */
export interface Wallet {
  walletId: number;
  currency: string;
  balance: string;
}

export interface Transaction {
  id: number;
  type: TransactionType;
  status: TransactionStatus;
  amount: string;
  currency: string;
  direction: 'SENT' | 'RECEIVED';
  counterpartyEmail: string | null;
  failureReason: string | null;
  /** The optional note written when the money moved: why it was spent or added. */
  remarks: string | null;
  createdAt: string;
  completedAt: string | null;
}

export interface StatementEntry {
  entryId: number;
  transactionId: number;
  direction: 'DEBIT' | 'CREDIT';
  amount: string;
  balanceAfter: string;
  remarks: string | null;
  createdAt: string;
}

/** Money in and out over the last `days` days (decision 0039). */
export interface WalletSummary {
  currency: string;
  moneyIn: string;
  moneyOut: string;
  days: number;
  since: string;
  /** The user's own limit for a calendar month, or null, and what this month used of it (decision 0057). */
  spendingLimit: string | null;
  spentThisMonth: string;
}

/** Where the money out of those days went (decision 0055). An item without an email is all withdrawals together. */
export interface WalletSpending {
  currency: string;
  total: string;
  items: { email: string | null; amount: string }[];
  other: string;
  days: number;
  since: string;
  /** Every day of the period, oldest first, also those without a payment (decision 0056). */
  daily: { date: string; moneyIn: string; moneyOut: string }[];
}

/** One page of a newest-first list. `nextCursor` is null on the last page (decision 0033). */
export interface CursorPage<T> {
  content: T[];
  size: number;
  nextCursor: string | null;
}

/** Adds the optional note to a request body only when something was written: no note means no field. */
export function withRemarks<T extends object>(body: T, remarks?: string): T & { remarks?: string } {
  const note = remarks?.trim();
  return note ? { ...body, remarks: note } : body;
}

interface ErrorBody {
  code: string;
  message: string;
  details?: string[];
  requestId?: string | null;
}

/** Every failed call becomes one of these: the server's error code and message, or a network failure. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly details: string[] = [],
    readonly requestId: string | null = null,
    readonly retryAfterSeconds: number | null = null,
  ) {
    super(message);
    this.name = 'ApiError';
  }

  /**
   * Whether repeating the very same request (same Idempotency-Key) is the right next step: the server may not have
   * answered, or asked to retry. A definite answer (a 4xx other than 429) means the request itself must change.
   */
  get retryable(): boolean {
    return this.status === 0 || this.status === 429 || this.status >= 500;
  }
}

export interface RequestOptions {
  /** GET without a body and POST with one, unless given. */
  method?: 'POST' | 'PUT' | 'DELETE';
  token?: string;
  body?: unknown;
  idempotencyKey?: string;
  signal?: AbortSignal;
}

export const PAGE_SIZE = 20;

export async function request<T>(path: string, options: RequestOptions = {}, fetchImpl: typeof fetch = fetch): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  if (options.token) headers.Authorization = `Bearer ${options.token}`;
  if (options.idempotencyKey) headers['Idempotency-Key'] = options.idempotencyKey;

  let response: Response;
  try {
    response = await fetchImpl(path, {
      method: options.method ?? (options.body === undefined ? 'GET' : 'POST'),
      headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      signal: options.signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error;
    throw new ApiError(0, 'NETWORK', 'Could not reach the server. Check your connection and try again.');
  }

  const text = await response.text();
  const data: unknown = text ? parseJson(text) : null;
  if (response.ok) return data as T;

  const body = isErrorBody(data) ? data : null;
  const retryAfter = response.headers.get('Retry-After');
  throw new ApiError(
    response.status,
    body?.code ?? `HTTP_${response.status}`,
    body?.message ?? `The server answered with status ${response.status}.`,
    body?.details ?? [],
    body?.requestId ?? response.headers.get('X-Request-Id'),
    retryAfter && /^\d+$/.test(retryAfter) ? Number(retryAfter) : null,
  );
}

function parseJson(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

function isErrorBody(value: unknown): value is ErrorBody {
  return typeof value === 'object' && value !== null
      && typeof (value as ErrorBody).code === 'string' && typeof (value as ErrorBody).message === 'string';
}

/** Builds a path with a query string, leaving out empty values. */
export function withQuery(path: string, params: Record<string, string | number | undefined | null>): string {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') query.set(key, String(value));
  }
  const text = query.toString();
  return text ? `${path}?${text}` : path;
}

/** A fresh Idempotency-Key: the server accepts [A-Za-z0-9_-]{1,64}, and a UUID fits. */
export function newIdempotencyKey(): string {
  return crypto.randomUUID();
}

// ---- the endpoints ----

export const api = {
  register: (email: string, password: string) =>
    request<RegisterResponse>('/api/v1/auth/register', { body: { email, password } }),

  login: (email: string, password: string) =>
    request<TokenResponse>('/api/v1/auth/login', { body: { email, password } }),

  /** The next access token, from the cookie this browser holds. Null when nobody is signed in here. */
  refresh: () => request<TokenResponse | null>('/api/v1/auth/refresh', { method: 'POST' }),

  logout: () => request<null>('/api/v1/auth/logout', { method: 'POST' }),

  wallet: (token: string) => request<Wallet>('/api/v1/wallet', { token }),

  summary: (token: string) => request<WalletSummary>('/api/v1/wallet/summary', { token }),

  spending: (token: string) => request<WalletSpending>('/api/v1/wallet/spending', { token }),

  setSpendingLimit: (token: string, amount: string | null) =>
    request<null>('/api/v1/wallet/spending-limit', amount === null ? { token, method: 'DELETE' } : { token, method: 'PUT', body: { amount } }),

  statement: (token: string, cursor?: string | null, month?: string, size = PAGE_SIZE) =>
    request<CursorPage<StatementEntry>>(withQuery('/api/v1/wallet/statement', { size, cursor, month }), { token }),

  history: (token: string, cursor?: string | null, type?: TransactionType | null, q?: string) =>
    request<CursorPage<Transaction>>(withQuery('/api/v1/transactions', { size: PAGE_SIZE, cursor, type, q }), { token }),

  deposit: (token: string, amount: string, idempotencyKey: string, remarks?: string) =>
    request<Transaction>('/api/v1/wallet/deposit', { token, body: withRemarks({ amount }, remarks), idempotencyKey }),

  withdraw: (token: string, amount: string, idempotencyKey: string, remarks?: string) =>
    request<Transaction>('/api/v1/wallet/withdraw', { token, body: withRemarks({ amount }, remarks), idempotencyKey }),

  transfer: (token: string, receiverEmail: string, amount: string, idempotencyKey: string, remarks?: string) =>
    request<Transaction>('/api/v1/transfers', { token, body: withRemarks({ receiverEmail, amount }, remarks), idempotencyKey }),
};
