import { useState, type CSSProperties, type PointerEvent } from 'react';
import type { WalletSpending } from '../api';
import { formatShortDate, shortMoney } from '../money';

/** Noon, so that no time zone turns the date into the one before. */
const dayOf = (date: string) => formatShortDate(`${date}T12:00`);

/**
 * Money in (up) and out (down) for each of the last days, on one scale. Pointing at or tapping a day shows its figures.
 * A screen reader gets the totals above it and the payments in Activity.
 */
export function DailyChart({ spending, hidden }: { spending: WalletSpending | null; hidden: boolean }) {
  const [picked, setPicked] = useState<number | null>(null);
  const days = spending?.daily ?? [];
  const mostIn = Math.max(0, ...days.map((d) => Number(d.moneyIn)));
  const mostOut = Math.max(0, ...days.map((d) => Number(d.moneyOut)));
  // The middle line sits where the tallest bar of each side just fits, so both sides share one scale.
  const up = mostIn + mostOut > 0 ? mostIn / (mostIn + mostOut) : 0.5;
  const day = picked === null ? undefined : days[picked];
  const money = (amount: string) => (hidden ? '••••' : shortMoney(amount, spending?.currency ?? 'INR'));

  function pick(event: PointerEvent<HTMLElement>) {
    const box = event.currentTarget.getBoundingClientRect();
    setPicked(Math.min(days.length - 1, Math.max(0, Math.floor(((event.clientX - box.left) / box.width) * days.length))));
  }

  return (
    <div className="daily" aria-hidden="true">
      <div className="daily-bars" style={{ '--up': up } as CSSProperties} onPointerMove={pick} onPointerDown={pick} onPointerLeave={(e) => e.pointerType === 'mouse' && setPicked(null)}>
        {days.map((d, i) => (
          <span key={d.date} data-picked={i === picked ? '' : undefined}
            style={{ '--in': Number(d.moneyIn) / (mostIn || 1), '--out': Number(d.moneyOut) / (mostOut || 1) } as CSSProperties} />
        ))}
      </div>
      <p>
        {day ? (
          <>
            <span>{dayOf(day.date)}</span>
            <span>{money(day.moneyIn)} in, {money(day.moneyOut)} out</span>
          </>
        ) : (
          <>
            <span>{days[0] && dayOf(days[0].date)}</span>
            <span>{days.length > 0 && 'Today'}</span>
          </>
        )}
      </p>
    </div>
  );
}
