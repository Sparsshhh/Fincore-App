import { useState } from 'react';
import type { WalletSpending } from '../api';
import { ringOf } from '../activity';
import { shortMoney } from '../money';

/**
 * Where the money went, as a ring with the total in the middle and the same figures beside it. Pointing at or tapping
 * a part shows it in the middle. The list alone says everything, so the ring is hidden from screen readers.
 */
export function SpendingRing({ spending, hidden }: { spending: WalletSpending; hidden: boolean }) {
  const [picked, setPicked] = useState<string | null>(null);
  const parts = ringOf(spending);
  const shown = parts.find((p) => p.name === picked);
  const money = (amount: string) => (hidden ? '••••' : shortMoney(amount, spending.currency));
  const pick = (name: string) => ({
    'data-dim': shown && shown.name !== name ? '' : undefined,
    onMouseEnter: () => setPicked(name),
    onClick: () => setPicked(name),
  });

  return (
    <div className="spending" onMouseLeave={() => setPicked(null)}>
      <div className="donut" aria-hidden="true">
        <svg viewBox="0 0 208 208">
          {parts.map((p) => (
            <circle
              key={p.name}
              data-hue={p.hue}
              cx="104"
              cy="104"
              r="90"
              pathLength="100"
              strokeDasharray={`${p.length} 100`}
              strokeDashoffset={-p.start}
              {...pick(p.name)}
            />
          ))}
        </svg>
        <p>
          <span className="small text-2">{shown ? shown.title : 'Went out'}</span>
          <strong>{money(shown ? shown.amount : spending.total)}</strong>
          <span className="small text-2">{shown ? shown.percent : `in ${spending.days} days`}</span>
        </p>
      </div>
      <ul>
        {parts.map((p) => (
          <li key={p.name} {...pick(p.name)}>
            <i data-hue={p.hue} aria-hidden="true" />
            <span className="tx-text">
              <span className="tx-title">{p.title}</span>
              {p.email && <span className="tx-sub" title={p.email}>{p.email}</span>}
            </span>
            <span className="amount">{money(p.amount)}<span className="tx-sub">{p.percent}</span></span>
          </li>
        ))}
      </ul>
    </div>
  );
}
