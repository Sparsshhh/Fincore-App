import { ArrowDownLeft, Plus, X } from 'lucide-react';
import { useEffect, useRef } from 'react';
import type { Transaction } from '../api';
import { displayName, headingOf, pairOf, titleOf } from '../activity';
import { describeFailure, formatShortDate, formatTime, formatWhen } from '../money';
import { Amount, Face, Pair } from './ui';

/** One payment in a list. The whole row is a button that opens its details. A refused payment carries a stamp. */
export function TransactionRow({ transaction: t, onSelect, showDate = false, hidden = false }: {
  transaction: Transaction;
  onSelect: (t: Transaction) => void;
  showDate?: boolean;
  hidden?: boolean;
}) {
  const when = showDate ? formatShortDate(t.createdAt) : formatTime(t.createdAt);
  return (
    <li>
      <button type="button" className="tx-row" onClick={() => onSelect(t)}>
        <Face>
          {t.type === 'DEPOSIT' ? <Plus size={20} /> : t.type === 'WITHDRAWAL' ? <ArrowDownLeft size={20} /> : displayName(t.counterpartyEmail ?? '?').charAt(0)}
        </Face>
        <span className="tx-text">
          <span className="tx-title">{titleOf(t)}</span>
          <span className="tx-sub" title={t.counterpartyEmail ?? undefined}>{when}{t.counterpartyEmail && `, ${t.counterpartyEmail}`}</span>
          {t.remarks && <span className="tx-sub tx-note">{t.remarks}</span>}
        </span>
        {t.status === 'FAILED' && <span className="stamp">Refused</span>}
        <Amount transaction={t} hidden={hidden} />
      </button>
    </li>
  );
}

/**
 * The full record of one payment, in a modal dialog. Open while `transaction` is set. Every way of closing it (the X,
 * Esc, a click outside) calls onClose, and the dialog follows that state: the browser's own close event is not relied
 * on, because it did not always arrive, and then the same row could not be opened again.
 * It shows both sides of the payment, as the double-entry ledger records them.
 */
export function TransactionDialog({ transaction: t, onClose }: { transaction: Transaction | null; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const element = dialog.current;
    if (!element) return;
    if (t && !element.open) element.showModal();
    if (!t && element.open) element.close();
  }, [t]);

  const sides = t ? pairOf(t) : null;
  return (
    <dialog // NOSONAR S1082: the click only closes the dialog from outside it; Esc does the same, through onCancel
      ref={dialog}
      className="dialog"
      aria-labelledby="tx-dialog-title"
      onCancel={(event) => {
        event.preventDefault(); // Esc: close through the state, like the X
        onClose();
      }}
      onClose={onClose}
      onClick={(event) => event.target === dialog.current && onClose()}
    >
      {t && sides && (
        <div className="dialog-body">
          <div className="dialog-head">
            <h2 id="tx-dialog-title">{headingOf(t)}</h2>
            <button type="button" className="round" aria-label="Close" onClick={onClose}>
              <X size={20} />
            </button>
          </div>
          <div className="dialog-amount">
            <Amount transaction={t} large />
            {t.status === 'FAILED' ? <span className="stamp">Refused</span> : <span className="text-2 small">{t.status === 'COMPLETED' ? 'Completed' : 'Pending'}</span>}
          </div>
          {t.status === 'COMPLETED' && (
            <Pair from={sides.from} to={sides.to} amount={t.amount} />
          )}
          <dl className="details">
            {t.status === 'FAILED' && (
              <div>
                <dt>Reason</dt>
                <dd>{describeFailure(t.failureReason)}. No money moved.</dd>
              </div>
            )}
            {t.remarks && (
              <div>
                <dt>Note</dt>
                <dd>{t.remarks}</dd>
              </div>
            )}
            <div>
              <dt>Date</dt>
              <dd>{formatWhen(t.createdAt)}</dd>
            </div>
            <div>
              <dt>Transaction</dt>
              <dd className="mono">#{t.id}</dd>
            </div>
            <div>
              <dt>Currency</dt>
              <dd>{t.currency}</dd>
            </div>
          </dl>
        </div>
      )}
    </dialog>
  );
}
