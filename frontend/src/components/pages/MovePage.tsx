import { ArrowLeft, Check } from 'lucide-react';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { flushSync } from 'react-dom';
import { api, ApiError, type Transaction, type Wallet } from '../../api';
import { looksLikeEmail, movePair, pairOf, recentRecipients } from '../../activity';
import { useIdempotencyKey } from '../../hooks';
import { addToAmount, amountProblem, formatMoney, formatWhen } from '../../money';
import { keepsKey, scopeOf } from '../../retryKey';
import { useSession } from '../../session';
import { ErrorNotice } from '../ErrorNotice';
import { PageHeader, Pair } from '../ui';

type Mode = 'send' | 'add' | 'withdraw';
type Step = 'form' | 'review' | 'done';

const COPY: Record<Mode, { title: string; subtitle: string; lead: string; confirm: string; done: string; quip: string; again: string; notePlaceholder: string }> = {
  send: {
    title: 'Send money',
    notePlaceholder: 'What is this for? For example, dinner on Friday',
    subtitle: 'To anyone with a FinCore account, by their email address.',
    lead: 'You are sending',
    confirm: 'Confirm and send',
    done: 'sent',
    quip: 'sent. no notes.',
    again: 'Send again',
  },
  add: {
    title: 'Add money',
    notePlaceholder: 'Where is this money from? For example, salary',
    subtitle: 'A demo top-up: there is no bank behind it, so the server allows it only when demo deposits are on.',
    lead: 'You are adding',
    confirm: 'Confirm and add',
    done: 'added to your wallet',
    quip: 'topped up. love to see it.',
    again: 'Add more',
  },
  withdraw: {
    title: 'Withdraw',
    notePlaceholder: 'What is it for? For example, rent',
    subtitle: 'Take money out of your wallet.',
    lead: 'You are withdrawing',
    confirm: 'Confirm and withdraw',
    done: 'withdrawn',
    quip: 'cashed out. enjoy.',
    again: 'Withdraw again',
  },
};

const REMARKS_MAX = 140;
const QUICK_AMOUNTS = ['100', '500', '1000', '5000'];

/**
 * Send, add and withdraw: enter the details, review them, confirm, see the result. Nothing is sent to the server until
 * the user confirms. The Idempotency-Key is kept for a retry after a failure that may not have been final, so pressing
 * Confirm again never moves money twice (see useIdempotencyKey).
 */
export function MovePage({ mode, wallet, payee }: { mode: Mode; wallet: Wallet | null; payee: string }) {
  const { session, authed, moved, go } = useSession();
  const copy = COPY[mode];
  const [step, setStep] = useState<Step>('form');
  const [amount, setAmount] = useState('');
  const [receiver, setReceiver] = useState(payee);
  const [remarks, setRemarks] = useState('');
  const [tried, setTried] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const [result, setResult] = useState<Transaction | null>(null);
  const [retried, setRetried] = useState(false);
  const [recipients, setRecipients] = useState<string[]>([]);
  const key = useIdempotencyKey();

  // A new step replaces the whole screen, so focus is moved onto it: it is read out, and the keyboard carries on there.
  const shown = useRef(step);
  useEffect(() => {
    if (shown.current === step) return;
    shown.current = step;
    document.querySelector<HTMLElement>('[data-step-focus]')?.focus();
  }, [step]);

  useEffect(() => {
    if (mode !== 'send') return;
    let current = true;
    authed(api.history(session.token, null, 'TRANSFER'))
      .then((page) => current && setRecipients(recentRecipients(page.content)))
      .catch(() => undefined); // suggestions are optional; the form works without them
    return () => {
      current = false;
    };
  }, [mode, session.token, authed]);

  const amountError = amountProblem(amount);
  const receiverError =
    mode !== 'send'
      ? null
      : !looksLikeEmail(receiver)
        ? 'Enter the email address of a FinCore account.'
        : receiver.trim().toLowerCase() === session.email
          ? 'You cannot send money to yourself.'
          : null;
  const currency = wallet?.currency ?? 'INR';
  const money = amountError ? '' : formatMoney(amount.trim(), currency);

  function edit(update: () => void) {
    update(); // the key is not dropped here: keyFor gives a different payment a different key by itself
    setError(null);
  }

  function review(event: FormEvent) {
    event.preventDefault();
    flushSync(() => setTried(true)); // the error text must be on the field before focus lands on it
    if (amountError || receiverError) {
      document.getElementById(receiverError ? 'receiver' : 'amount')?.focus();
      return;
    }
    setStep('review');
  }

  async function confirm() {
    setBusy(true);
    setError(null);
    const value = amount.trim();
    const scope = scopeOf(session.email, mode, receiver, value, remarks);
    try {
      const again = key.stored(scope); // the server then answers with the first try's payment, if that one arrived
      const call =
        mode === 'send'
          ? api.transfer(session.token, receiver.trim(), value, key.current(scope), remarks)
          : mode === 'add'
            ? api.deposit(session.token, value, key.current(scope), remarks)
            : api.withdraw(session.token, value, key.current(scope), remarks);
      const transaction = await authed(call);
      key.reset(scope);
      setResult(transaction);
      setRetried(again);
      setStep('done');
      moved();
    } catch (caught) {
      const failure = caught instanceof ApiError ? caught : new ApiError(0, 'UNKNOWN', String(caught));
      if (!keepsKey(failure)) key.reset(scope);
      if (!failure.retryable) moved(); // a refused movement is stored too, and shows in the activity
      setError(
        mode === 'add' && failure.status === 404
          ? new ApiError(404, 'DEMO_DEPOSITS_OFF', 'Adding money is switched off on this server.', [], failure.requestId)
          : failure,
      );
    } finally {
      setBusy(false);
    }
  }

  function startOver() {
    setStep('form');
    setAmount('');
    setReceiver('');
    setRemarks('');
    setTried(false);
    setError(null);
    setResult(null);
  }

  if (step === 'done' && result) {
    return (
      <div className="page page-narrow">
        <section className="card done-card" data-step-focus tabIndex={-1} aria-labelledby={retried ? 'done-amount done-text done-note' : 'done-amount done-text'}>
          <span className="done-icon" aria-hidden="true">
            <Check size={26} strokeWidth={2} />
          </span>
          <h1 id="done-amount" className="done-amount">{formatMoney(result.amount, result.currency)}</h1>
          <p id="done-text" className="text-2">
            {copy.done}
            {result.counterpartyEmail ? ` to ${result.counterpartyEmail}` : ''}
          </p>
          {retried ? (
            <p id="done-note" className="notice">
              You tried this before, so it went through only once, on {formatWhen(result.createdAt)}. If you meant to do it
              twice, do it once more.
            </p>
          ) : (
            <p className="quip">{copy.quip}</p>
          )}
          <Pair from={pairOf(result).from} to={pairOf(result).to} amount={result.amount} />
          <dl className="details details-compact">
            <div>
              <dt>Transaction</dt>
              <dd className="mono">#{result.id}</dd>
            </div>
            <div>
              <dt>Date</dt>
              <dd>{formatWhen(result.createdAt)}</dd>
            </div>
            <div>
              <dt>Status</dt>
              <dd>Completed</dd>
            </div>
            {result.remarks && (
              <div>
                <dt>Note</dt>
                <dd>{result.remarks}</dd>
              </div>
            )}
          </dl>
          <div className="actions actions-stack">
            <button type="button" className="button button-primary" onClick={() => go('home')}>
              Back to home
            </button>
            <button type="button" className="button button-secondary" onClick={startOver}>
              {copy.again}
            </button>
          </div>
        </section>
      </div>
    );
  }

  if (step === 'review') {
    return (
      <div className="page page-narrow">
        <button type="button" className="back" onClick={() => setStep('form')} disabled={busy}>
          <ArrowLeft size={16} strokeWidth={2} aria-hidden="true" />
          Edit
        </button>
        <section className="card review-card" data-step-focus tabIndex={-1} aria-labelledby="review-title review-amount">
          <p id="review-title" className="label">{copy.lead}</p>
          <p id="review-amount" className="review-amount">{money}</p>
          <Pair from={movePair(mode, receiver.trim()).from} to={movePair(mode, receiver.trim()).to} amount={amount.trim()} />
          {((mode !== 'add' && wallet) || remarks.trim()) && (
            <dl className="details">
              {remarks.trim() && (
                <div>
                  <dt>Note</dt>
                  <dd>{remarks.trim()}</dd>
                </div>
              )}
              {mode !== 'add' && wallet && (
                <div>
                  <dt>Available in your {currency} wallet</dt>
                  <dd>{formatMoney(wallet.balance, wallet.currency)}</dd>
                </div>
              )}
            </dl>
          )}
          <ErrorNotice error={error} />
          {error?.retryable && <p className="text-2 small">It is safe to confirm again: it will not be done twice.</p>}
          <button type="button" className="button button-primary button-block" onClick={confirm} disabled={busy}>
            {busy ? 'Working…' : copy.confirm}
          </button>
        </section>
      </div>
    );
  }

  return (
    <div className="page page-narrow">
      <PageHeader title={copy.title} subtitle={copy.subtitle} />
      <form className="card form-card" onSubmit={review} noValidate>
        {mode === 'send' && (
          <div className="field">
            <label htmlFor="receiver">To</label>
            <input
              id="receiver"
              data-step-focus
              type="email"
              autoComplete="off"
              placeholder="name@example.com"
              maxLength={255}
              value={receiver}
              aria-invalid={tried && receiverError !== null}
              aria-describedby={tried && receiverError ? 'receiver-error' : undefined}
              onChange={(e) => edit(() => setReceiver(e.target.value))}
            />
            {tried && receiverError && <small id="receiver-error" className="field-error">{receiverError}</small>}
            {recipients.length > 0 && (
              <div className="chips" role="group" aria-label="Recent recipients">
                {recipients.map((email) => (
                  <button key={email} type="button" className="chip" onClick={() => edit(() => setReceiver(email))}>
                    {email}
                  </button>
                ))}
              </div>
            )}
          </div>
        )}

        <div className="field">
          <label htmlFor="amount">Amount</label>
          <div className="amount-input">
            <span aria-hidden="true">₹</span>
            <input
              id="amount"
              data-step-focus={mode === 'send' ? undefined : true}
              inputMode="decimal"
              autoComplete="off"
              placeholder="0.00"
              value={amount}
              aria-invalid={tried && amountError !== null}
              aria-describedby={tried && amountError ? 'amount-error' : undefined}
              onChange={(e) => edit(() => setAmount(e.target.value))}
            />
          </div>
          {tried && amountError && <small id="amount-error" className="field-error">{amountError}</small>}
          <div className="chips" role="group" aria-label="Quick amounts">
            {QUICK_AMOUNTS.map((value) => (
              <button key={value} type="button" className="chip" onClick={() => edit(() => setAmount(addToAmount(amount, value)))}>
                {formatMoney(value, currency).replace('.00', '')}
              </button>
            ))}
          </div>
          {mode !== 'add' && wallet && (
            <small className="text-2">Available: {formatMoney(wallet.balance, wallet.currency)}</small>
          )}
        </div>

        <div className="field">
          <label htmlFor="remarks">
            Note <span className="text-2">(optional)</span>
          </label>
          <input
            id="remarks"
            autoComplete="off"
            maxLength={REMARKS_MAX}
            placeholder={copy.notePlaceholder}
            value={remarks}
            onChange={(e) => edit(() => setRemarks(e.target.value))}
          />
          <small className="text-2">Saved with this payment in your statement. {REMARKS_MAX - remarks.length} characters left.</small>
        </div>

        <button type="submit" className="button button-primary button-block">
          Review
        </button>
      </form>
    </div>
  );
}
