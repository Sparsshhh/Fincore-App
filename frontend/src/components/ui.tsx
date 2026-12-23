// Small presentational pieces shared by every page.
import { ArrowDownLeft, ArrowUpRight, Ban, Eye, EyeOff, Plus, type LucideIcon } from 'lucide-react';
import type { ReactNode } from 'react';
import type { Transaction } from '../api';
import { isOutgoing, kindOf, type Kind } from '../activity';
import { formatMoney, formatNumber, moneyParts } from '../money';
import Counter from './reactbits/Counter';

const KIND_ICON: Record<Kind, LucideIcon> = {
  sent: ArrowUpRight,
  received: ArrowDownLeft,
  added: Plus,
  withdrawn: ArrowDownLeft,
};

/** The round icon at the start of a transaction row. */
export function TxIcon({ transaction }: { transaction: Transaction }) {
  if (transaction.status === 'FAILED') {
    return (
      <span className="tx-icon tx-icon-failed" aria-hidden="true">
        <Ban size={16} strokeWidth={1.75} />
      </span>
    );
  }
  const kind = kindOf(transaction);
  const Icon = KIND_ICON[kind];
  return (
    <span className={`tx-icon tx-icon-${kind}`} aria-hidden="true">
      <Icon size={16} strokeWidth={1.75} />
    </span>
  );
}

/** A signed amount: "+₹50.00" in green for money in, "−₹250.00" for money out, struck through if refused. */
export function Amount({ transaction, large = false }: { transaction: Transaction; large?: boolean }) {
  const money = formatMoney(transaction.amount, transaction.currency);
  const refused = transaction.status === 'FAILED';
  const out = isOutgoing(transaction);
  const className = ['amount', large ? 'amount-large' : '', refused ? 'amount-refused' : out ? 'amount-out' : 'amount-in']
    .filter(Boolean)
    .join(' ');
  return <span className={className}>{`${out ? '−' : '+'}${money}`}</span>;
}

export function PageHeader({ title, subtitle, action }: { title: string; subtitle?: string; action?: ReactNode }) {
  return (
    <header className="page-header">
      <div>
        <h1>{title}</h1>
        {subtitle && <p className="text-2">{subtitle}</p>}
      </div>
      {action}
    </header>
  );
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

/** The wallet balance, large: the number opens Add money, and the eye hides it from onlookers. */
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
      <span className="balance-label text-2 small">
        Your balance
        <button type="button" className="icon-button" aria-label="Hide balance" aria-pressed={hidden} onClick={onToggleHidden}>
          <Toggle size={16} strokeWidth={1.75} aria-hidden="true" />
        </button>
      </span>
      {parts ? (
        <a className="balance-link" href="#/add" title="Add money">
          <strong className="money">
            <span className="sr">{hidden ? 'Balance hidden' : formatMoney(amount as string, currency)}. Add money</span>
            <span aria-hidden="true">
              <span className="money-sym">{parts.symbol}</span>
              {hidden ? (
                <span className="money-hidden">••••</span>
              ) : (
                <>
                  {/* The whole rupees roll to each new value, and in from zero when the page opens. */}
                  <Counter value={Number(parts.whole.replaceAll(',', ''))} locale="en-IN" fontSize="1em" />
                  <span className="money-paise">{parts.fraction}</span>
                </>
              )}
            </span>
          </strong>
        </a>
      ) : (
        <strong className="money">—</strong>
      )}
    </div>
  );
}

/** The FinCore mark: two bars, one paid out and one received, offset like the two sides of a ledger entry. */
export function BrandMark() {
  return (
    <svg className="brand-mark" viewBox="0 0 32 32" aria-hidden="true">
      <rect width="32" height="32" rx="8" fill="currentColor" />
      <rect x="6" y="9" width="14" height="5" rx="1.5" fill="var(--accent-fg)" />
      <rect x="12" y="18" width="14" height="5" rx="1.5" fill="var(--accent-fg)" opacity="0.72" />
    </svg>
  );
}
