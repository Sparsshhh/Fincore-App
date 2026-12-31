import { TriangleAlert } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { api, ApiError, type WalletSummary } from '../api';
import { limitOf } from '../activity';
import { amountProblem, cleanAmount, groupAmount, shortMoney } from '../money';
import { useSession } from '../session';
import { ErrorNotice } from './ErrorNotice';

/** The user's own limit for a calendar month, and how much of it is used. It warns; it never stops a payment (0057). */
export function SpendingLimit({ summary, hidden }: { summary: WalletSummary; hidden: boolean }) {
  const { authed, moved } = useSession();
  const [typed, setTyped] = useState<string | null>(null); // null: not being edited
  const [tried, setTried] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const money = (amount: string) => (hidden ? '••••' : shortMoney(amount, summary.currency));
  const limit = limitOf(summary);
  const problem = amountProblem((typed ?? '').replace(/\.$/, ''));

  async function save(amount: string | null) {
    setBusy(true);
    setError(null);
    try {
      await authed((token) => api.setSpendingLimit(token, amount));
      setTyped(null);
      moved(); // reads the summary again
    } catch (caught) {
      setError(caught instanceof ApiError ? caught : new ApiError(0, 'UNKNOWN', String(caught)));
    } finally {
      setBusy(false);
    }
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    setTried(true);
    if (typed !== null && !problem) void save(typed.replace(/\.$/, ''));
  }

  function edit() {
    setTried(false);
    setError(null);
    setTyped(summary.spendingLimit?.replace(/\.00$/, '') ?? '');
  }

  if (typed !== null) {
    return (
      <form className="panel limit" onSubmit={submit} noValidate>
        <div className="field">
          <label htmlFor="limit">Most you want to spend in a month</label>
          <input
            id="limit"
            autoFocus
            inputMode="decimal"
            autoComplete="off"
            placeholder="5,000"
            value={groupAmount(typed)}
            aria-invalid={tried && problem !== null}
            aria-describedby={tried && problem ? 'limit-error' : 'limit-hint'}
            onChange={(e) => setTyped(cleanAmount(e.target.value))}
          />
          {tried && problem
            ? <small id="limit-error" className="field-error">{problem}</small>
            : <small id="limit-hint" className="text-2">You get a warning near it. Payments still go through.</small>}
        </div>
        <ErrorNotice error={error} />
        <div className="limit-buttons">
          <button type="submit" className="button button-primary" disabled={busy}>Save limit</button>
          <button type="button" className="button button-secondary" onClick={() => setTyped(null)}>Cancel</button>
          {limit && <button type="button" className="link" disabled={busy} onClick={() => save(null)}>Remove limit</button>}
        </div>
      </form>
    );
  }

  return (
    <section className="panel limit" data-state={limit?.state}>
      <div className="limit-head">
        <span className="tx-text">
          <span className="tx-title">Monthly limit</span>
          <span className="tx-sub">{limit ? `${money(summary.spentThisMonth)} of ${money(limit.amount)} this month` : 'Get a warning before you spend too much'}</span>
        </span>
        <button type="button" className="chip" onClick={edit}>{limit ? 'Change' : 'Set'}<span className="sr"> monthly limit</span></button>
      </div>
      {limit && (
        <>
          <svg width="100%" height="8" aria-hidden="true">
            <rect width="100%" height="8" rx="4" />
            <rect width={`${Math.min(100, limit.percent)}%`} height="8" rx="4" />
          </svg>
          <p className="small">
            {limit.state !== 'fine' && <TriangleAlert size={16} aria-hidden="true" />}
            {limit.state === 'over' ? `${money(limit.left.replace('-', ''))} over your limit` : `${money(limit.left)} left, ${limit.percent}% used`}
          </p>
        </>
      )}
    </section>
  );
}
