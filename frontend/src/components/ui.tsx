// Small presentational pieces shared by every page.
import { Eye, EyeOff, type LucideIcon } from 'lucide-react';
import type { CSSProperties, ReactNode } from 'react';
import type { Transaction } from '../api';
import { isOutgoing } from '../activity';
import { formatMoney, formatNumber, moneyParts } from '../money';
import Counter from './reactbits/Counter';

/** A signed amount: "+₹50.00" in green for money in, "−₹250.00" for money out, struck through if refused. */
export function Amount({ transaction, large = false, hidden = false }: { transaction: Transaction; large?: boolean; hidden?: boolean }) {
  const money = hidden ? '••••' : formatMoney(transaction.amount, transaction.currency);
  const refused = transaction.status === 'FAILED';
  const out = isOutgoing(transaction);
  const className = ['amount', large ? 'amount-large' : '', refused ? 'amount-refused' : out ? 'amount-out' : 'amount-in']
    .filter(Boolean)
    .join(' ');
  return <span className={className}>{`${out ? '−' : '+'}${money}`}</span>;
}

/** The round picture at the start of a row: a person's initial, or a sign for money added or withdrawn. */
export function Face({ children, large = false }: { children: ReactNode; large?: boolean }) {
  return <span className={large ? 'face face-large' : 'face'} aria-hidden="true">{children}</span>;
}

/** How wide a figure is, in ems of the bold system font, a little on the wide side. styles.css divides the room by it. */
export function wideAs(figure: string): number {
  return [...figure].reduce((ems, sign) => ems + (/[.,]/.test(sign) ? 0.32 : 0.66), 0);
}

export function EmptyState({ icon: Icon, title, text, action }: { icon: LucideIcon; title: string; text: string; action?: ReactNode }) {
  return (
    <div className="empty">
      <span className="empty-icon" aria-hidden="true">
        <Icon size={20} strokeWidth={1.5} />
      </span>
      <p className="empty-title">{title}</p>
      <p className="text-2 small">{text}</p>
      {action}
    </div>
  );
}

/** Grey placeholder rows while a list loads, so the page does not jump when the data arrives. */
export function SkeletonRows({ rows = 4 }: { rows?: number }) {
  return (
    <div className="skeleton-rows" aria-hidden="true">
      {Array.from({ length: rows }, (_, i) => (
        <div key={i} className="skeleton-row">
          <span className="skeleton skeleton-circle" />
          <span className="skeleton-lines">
            <span className="skeleton skeleton-line" />
            <span className="skeleton skeleton-line skeleton-line-short" />
          </span>
          <span className="skeleton skeleton-amount" />
        </div>
      ))}
    </div>
  );
}

/** Both sides of a payment, as the double-entry ledger writes it: who pays out and who receives the same amount. */
export function Pair({ from, to, amount }: { from: string; to: string; amount: string }) {
  return (
    <div className="pair" role="group" aria-label="Both sides of this payment">
      <div>
        <span className="text-2 small">Paid out by</span>
        <span className="pair-name">{from}</span>
        <span className="pair-amount">−{formatNumber(amount)}</span>
      </div>
      <div>
        <span className="text-2 small">Received by</span>
        <span className="pair-name">{to}</span>
        <span className="pair-amount pair-in">+{formatNumber(amount)}</span>
      </div>
    </div>
  );
}

/** The wallet balance, large: the number opens Add money, and the eye hides every amount on Home from onlookers. */
export function Balance({ amount, currency, hidden, onToggleHidden }: {
  amount: string | null;
  currency: string;
  hidden: boolean;
  onToggleHidden: () => void;
}) {
  const parts = amount === null ? null : moneyParts(amount, currency);
  const Toggle = hidden ? EyeOff : Eye;
  return (
    <div className="balance" aria-live="polite">
      <span className="balance-label">
        Balance
        <button type="button" className="eye" aria-label="Hide amounts" aria-pressed={hidden} onClick={onToggleHidden}>
          <Toggle size={16} aria-hidden="true" />
        </button>
      </span>
      {parts ? (
        <a className="money" href="#/add" title="Add money" style={{ '--ems': wideAs(`${parts.symbol}${parts.whole}${parts.fraction}`) } as CSSProperties}>
          <span className="sr">{hidden ? 'Balance hidden' : formatMoney(amount as string, currency)}. Add money</span>
          <span aria-hidden="true">
            {parts.symbol}
            {hidden ? (
              '••••'
            ) : (
              <>
                {/* The rupees roll to each new value, but not each time Home opens: a balance that did not change stands still. */}
                <Counter value={Number(parts.whole.replaceAll(',', ''))} locale="en-IN" fontSize="1em" intro={false} />
                {parts.fraction}
              </>
            )}
          </span>
        </a>
      ) : (
        <span className="money">—</span>
      )}
    </div>
  );
}

/** The FinCore mark: two bars, one paid out and one received, offset like the two sides of a ledger entry. */
export function BrandMark() {
  return (
    <svg className="brand-mark" viewBox="0 0 34 20" fill="currentColor" aria-hidden="true">
      <rect width="24" height="8" rx="2.5" />
      <rect x="10" y="12" width="24" height="8" rx="2.5" opacity="0.65" />
    </svg>
  );
}
