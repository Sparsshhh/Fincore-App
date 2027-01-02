import { ArrowDownLeft, Plus, TriangleAlert } from 'lucide-react';
import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties, type FormEvent } from 'react';
import { flushSync } from 'react-dom';
import { api, ApiError, type Transaction, type Wallet, type WalletSummary } from '../api';
import { displayName, limitOf, looksLikeEmail } from '../activity';
import { useIdempotencyKey } from '../hooks';
import { addToAmount, amountProblem, caretIn, cleanAmount, formatWhen, groupAmount, minus, shortMoney } from '../money';
import { keepsKey, scopeOf } from '../retryKey';
import { useSession } from '../session';
import { ErrorNotice } from './ErrorNotice';
import { Face, wideAs } from './ui';

export type Mode = 'send' | 'add' | 'withdraw';
type Step = 'who' | 'amount' | 'sending' | 'done';

const COPY: Record<Mode, { title: string; confirm: string; doing: string; done: string; quip: string; note: string }> = {
  send: { title: 'Send money', confirm: 'Confirm', doing: 'Sending…', done: 'Sent', quip: 'sent. no notes.', note: 'For example, dinner on Friday' },
  add: { title: 'Add money', confirm: 'Add money', doing: 'Adding…', done: 'Added to your wallet', quip: 'topped up. love to see it.', note: 'For example, salary' },
  withdraw: { title: 'Withdraw', confirm: 'Withdraw', doing: 'Withdrawing…', done: 'Withdrawn', quip: 'cashed out. enjoy.', note: 'For example, rent' },
};

const REMARKS_MAX = 140;
const QUICK_AMOUNTS = ['100', '500', '1000'];
const DONE_MS = 1700;

/**
 * Send, add and withdraw, in one sheet over the wallet: who (only when sending), how much, confirm, result. Nothing goes
 * to the server until the user confirms. Confirm changes the screen at once, but only to "sending": the server may still
 * refuse, and then the amount comes back with the reason. Money is never called sent before the server has said so
 * (decision 0053). The Idempotency-Key is kept for a retry after a failure that may not have been final, so pressing
 * Confirm again never moves money twice (see useIdempotencyKey).
 */
export function MoveSheet({ mode, wallet, summary, payee, people, hidden, onClose }: {
  mode: Mode;
  wallet: Wallet | null;
  summary: WalletSummary | null;
  payee: string;
  people: string[];
  hidden: boolean;
  onClose: (paid: boolean) => void;
}) {
  const { session, authed, moved } = useSession();
  const copy = COPY[mode];
  const [step, setStep] = useState<Step>(mode === 'send' && !payee ? 'who' : 'amount');
  const [receiver, setReceiver] = useState(payee);
  const [typed, setTyped] = useState({ amount: '', after: 0 }); // `after`: how many characters follow the caret
  const [remarks, setRemarks] = useState('');
  const [tried, setTried] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const [retriedAt, setRetriedAt] = useState<string | null>(null);
  const dialog = useRef<HTMLDialogElement>(null);
  const field = useRef<HTMLInputElement>(null);
  const closing = useRef(false);
  const owed = useRef<{ confirmed?: Transaction } | null>(null);
  const key = useIdempotencyKey();

  useEffect(() => {
    const sheet = dialog.current;
    if (sheet && !sheet.open) sheet.showModal();
    // A phone's keyboard covers the bottom of the page without making it smaller, so the sheet is lifted by its height.
    const view = window.visualViewport;
    const lift = () => {
      const covered = view && view.scale < 1.01 ? window.innerHeight - view.height - view.offsetTop : 0;
      sheet?.style.setProperty('--keyboard', `${Math.max(0, covered)}px`);
    };
    view?.addEventListener('resize', lift);
    view?.addEventListener('scroll', lift);
    return () => {
      view?.removeEventListener('resize', lift);
      view?.removeEventListener('scroll', lift);
    };
  }, []);

  // The wallet behind the sheet catches up when the sheet goes, whichever way it goes, so the balance is seen changing.
  const movedRef = useRef(moved);
  movedRef.current = moved;
  useEffect(
    () => () => {
      if (owed.current) movedRef.current(owed.current.confirmed);
    },
    [],
  );

  // Each step puts the keyboard where it carries on; a safe retry only needs the button again.
  useEffect(() => {
    dialog.current?.querySelector<HTMLElement>(error?.retryable ? '[type=submit]' : '[data-focus]')?.focus();
  }, [step, error]);

  useEffect(() => {
    if (step !== 'done' || retriedAt) return; // that notice has to be read, so it waits for the user
    const timer = setTimeout(close, DONE_MS);
    return () => clearTimeout(timer);
  }, [step, retriedAt]);

  const shown = groupAmount(typed.amount);
  useLayoutEffect(() => {
    if (document.activeElement !== field.current) return;
    const at = caretIn(shown, typed.after);
    field.current?.setSelectionRange(at, at);
  }, [typed, shown]);

  async function close() {
    if (step === 'sending' || closing.current) return;
    closing.current = true;
    dialog.current?.setAttribute('data-closing', '');
    const duration = window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 240;
    await dialog.current
      ?.animate([{ translate: '0 0' }, { translate: '0 110%' }], { duration, easing: 'cubic-bezier(.5, 0, .9, .4)', fill: 'forwards' })
      .finished.catch(() => undefined); // a cancelled animation must not leave the sheet stuck open
    onClose(owed.current?.confirmed !== undefined);
  }

  const currency = wallet?.currency ?? 'INR';
  const amount = typed.amount.replace(/\.$/, '');
  const amountError = amountProblem(amount);
  const to = receiver.trim();
  const receiverError = !looksLikeEmail(to)
    ? 'Enter the email address of a FinCore account.'
    : to.toLowerCase() === session.email
      ? 'You cannot send money to yourself.'
      : null;
  const name = displayName(to);
  const left = wallet && mode !== 'add' && !amountError ? minus(wallet.balance, amount) : null;
  const overLimit = summary !== null && mode !== 'add' && !amountError && limitOf(summary, amount)?.state === 'over';
  const enough = left !== null && Number(left) >= 0;

  function setAmount(value: string, after = 0) {
    setTyped({ amount: value, after }); // the retry key needs no reset: a different payment gets a different key by itself
    setError(null);
  }

  function choose(email: string) {
    setReceiver(email);
    setTried(false);
    setError(null);
    setStep('amount');
  }

  function pickReceiver(event: FormEvent) {
    event.preventDefault();
    flushSync(() => setTried(true)); // the error text must be on the field before focus lands on it
    if (receiverError) document.getElementById('receiver')?.focus();
    else choose(to);
  }

  function settle(confirmed?: Transaction) {
    if (dialog.current) owed.current = { confirmed };
    else moved(confirmed); // the user already left with the browser's back button
  }

  async function confirm(event: FormEvent) {
    event.preventDefault();
    if (step !== 'amount') return;
    flushSync(() => setTried(true));
    if (amountError) {
      field.current?.focus();
      return;
    }
    setStep('sending');
    setError(null);
    const scope = scopeOf(session.email, mode, receiver, amount, remarks);
    try {
      const again = key.stored(scope); // the server then answers with the first try's payment, if that one arrived
      const call = (token: string) =>
        mode === 'send'
          ? api.transfer(token, to, amount, key.current(scope), remarks)
          : mode === 'add'
            ? api.deposit(token, amount, key.current(scope), remarks)
            : api.withdraw(token, amount, key.current(scope), remarks);
      const transaction = await authed(call);
      key.reset(scope);
      settle(transaction);
      setRetriedAt(again ? transaction.createdAt : null);
      setStep('done');
    } catch (caught) {
      const failure = caught instanceof ApiError ? caught : new ApiError(0, 'UNKNOWN', String(caught));
      if (!keepsKey(failure)) key.reset(scope);
      if (!failure.retryable) settle(); // a refused movement is stored too, and shows in the activity
      setError(
        mode === 'add' && failure.status === 404
          ? new ApiError(404, 'DEMO_DEPOSITS_OFF', 'Adding money is switched off on this server.', [], failure.requestId)
          : failure,
      );
      setStep(failure.code === 'RECEIVER_NOT_FOUND' ? 'who' : 'amount');
    }
  }

  const busy = step === 'sending' || step === 'done';
  return (
    <dialog // NOSONAR S1082: the click only closes the sheet from outside it; Esc does the same, through onCancel
      ref={dialog}
      className="sheet"
      aria-labelledby="sheet-title"
      onCancel={(event) => {
        event.preventDefault(); // Esc: close through close(), which waits for a payment on its way
        void close();
      }}
      onClick={(event) => event.target === dialog.current && void close()}
    >
      {step === 'who' ? (
        <form className="sheet-body" onSubmit={pickReceiver} noValidate>
          <h2 id="sheet-title">{copy.title}</h2>
          <div className="field">
            <label htmlFor="receiver">To</label>
            <input
              id="receiver"
              data-focus
              type="email"
              autoComplete="off"
              placeholder="name@example.com"
              maxLength={255}
              value={receiver}
              aria-invalid={tried && receiverError !== null}
              aria-describedby={tried && receiverError ? 'receiver-error' : undefined}
              onChange={(e) => {
                setReceiver(e.target.value);
                setError(null);
              }}
            />
            {tried && receiverError && <small id="receiver-error" className="field-error">{receiverError}</small>}
          </div>
          <ErrorNotice error={error} />
          {people.length > 0 && (
            <ul className="people" aria-label="People to pay">
              {people.map((email) => (
                <li key={email}>
                  <button type="button" className="tx-row" onClick={() => choose(email)}>
                    <Face>{displayName(email).charAt(0)}</Face>
                    <span className="tx-text">
                      <span className="tx-title">{displayName(email)}</span>
                      <span className="tx-sub">{email}</span>
                    </span>
                  </button>
                </li>
              ))}
            </ul>
          )}
          <button type="submit" className="button button-primary">Continue</button>
        </form>
      ) : (
        <form className="sheet-body" onSubmit={confirm} noValidate>
          <div className="sheet-head">
            <Face large>{mode === 'send' ? name.charAt(0) : mode === 'add' ? <Plus size={24} /> : <ArrowDownLeft size={24} />}</Face>
            <h2 id="sheet-title">{mode === 'send' ? `Pay ${name}` : copy.title}</h2>
            {mode === 'send' && (
              <p className="sheet-to text-2 small">
                {to}{' '}
                {!busy && (
                  <button type="button" className="link" onClick={() => setStep('who')}>
                    Change<span className="sr"> who you are paying</span>
                  </button>
                )}
              </p>
            )}
            {mode === 'add' && <p className="text-2 small">A demo top-up: there is no bank behind it.</p>}
          </div>

          <div className="sheet-amount">
            <label className="amount-field" style={{ '--ems': wideAs(`₹${shown || '0'}`) } as CSSProperties}>
              <span className="sr">Amount in rupees</span>
              <span aria-hidden="true">₹</span>
              <span className="amount-fit">
                <span aria-hidden="true">{shown || '0'}</span>
                <input
                  ref={field}
                  data-focus={busy ? undefined : true}
                  inputMode="decimal"
                  autoComplete="off"
                  placeholder="0"
                  value={shown}
                  readOnly={busy}
                  aria-invalid={tried && amountError !== null}
                  aria-describedby={tried && amountError ? 'amount-error' : undefined}
                  onChange={({ target }) =>
                    setAmount(cleanAmount(target.value), target.value.slice(target.selectionStart ?? target.value.length).replaceAll(',', '').length)
                  }
                />
              </span>
            </label>
            {tried && amountError && !busy && <small id="amount-error" className="field-error">{amountError}</small>}
          </div>

          <div className="chips" role="group" aria-label="Quick amounts">
            {QUICK_AMOUNTS.map((value) => (
              <button key={value} type="button" className="chip" disabled={busy} onClick={() => setAmount(addToAmount(amount, value))}>
                +{shortMoney(value, currency)}
              </button>
            ))}
            <button type="button" className="chip" disabled={busy} onClick={() => {
              setAmount('');
              field.current?.focus();
            }}>
              Clear
            </button>
          </div>

          <div className="field">
            <label htmlFor="remarks">Note <span className="text-2">(optional)</span></label>
            <input id="remarks" autoComplete="off" maxLength={REMARKS_MAX} placeholder={copy.note} readOnly={busy} value={remarks} onChange={(e) => {
              setRemarks(e.target.value);
              setError(null);
            }} />
          </div>

          {wallet && (
            <div className="from">
              <span className="from-card" aria-hidden="true" />
              <span>
                <span className="tx-title">FinCore Cash</span>
                <span className="tx-sub">
                  {hidden ? 'Balance hidden' : enough ? `${shortMoney(left, currency)} left after this` : `${shortMoney(wallet.balance, currency)} available`}
                </span>
              </span>
            </div>
          )}

          {overLimit && !busy && (
            <p className="notice small"><TriangleAlert size={16} aria-hidden="true" className="notice-icon" />This goes over the monthly limit you set.</p>
          )}
          <ErrorNotice error={error} />
          {error?.retryable && <p className="text-2 small">It is safe to confirm again: it will not be done twice.</p>}

          <div className="confirm" data-step={step}>
            <button type="submit" className="button button-primary" aria-disabled={busy}>{copy.confirm}</button>
            {busy && (
              <svg className="ring" viewBox="0 0 68 68" aria-hidden="true">
                <circle cx="34" cy="34" r="30" />
                <circle className="ring-run" cx="34" cy="34" r="30" pathLength="100" />
                <path className="ring-tick" d="m21 35 9 9 17-19" pathLength="100" />
              </svg>
            )}
          </div>
          <div className="sheet-status" role="status">
            {step === 'sending' && <p className="tx-title">{copy.doing}</p>}
            {step === 'done' && <p className="tx-title">{copy.done}{mode === 'send' ? ` to ${name}` : ''}</p>}
            {step === 'done' && !retriedAt && <p className="text-2 small">{copy.quip}</p>}
            {step === 'done' && retriedAt && (
              <p className="notice">
                You tried this before, so it went through only once, on {formatWhen(retriedAt)}. If you meant to do it twice,
                do it once more.
              </p>
            )}
          </div>
          {step === 'done' && retriedAt && <button type="button" className="button button-secondary" data-focus onClick={close}>Done</button>}
        </form>
      )}
    </dialog>
  );
}
