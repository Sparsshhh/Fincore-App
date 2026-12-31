import { ChevronDown, FileText } from 'lucide-react';
import { useEffect, useState } from 'react';
import { api, ApiError, type CursorPage, type StatementEntry } from '../../api';
import { useCursorList } from '../../hooks';
import { formatNumber, formatShortDate } from '../../money';
import { useSession } from '../../session';
import { csvOf, lastMonths, monthName } from '../../statement';
import { lightUp } from '../../theme';
import { ErrorNotice } from '../ErrorNotice';
import { LoadMore } from '../LoadMore';
import { PaperStatement } from '../PaperStatement';
import { EmptyState, SkeletonRows } from '../ui';

/** The wallet's ledger as a passbook: every entry with money paid out and received in their own columns and the balance after it. */
export function StatementPage({ currency }: { currency: string }) {
  const { session, authed, version } = useSession();
  const [month, setMonth] = useState(''); // '' is all of them
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const [paper, setPaper] = useState<StatementEntry[] | null>(null);
  const period = month ? monthName(month) : 'All months';
  const list = useCursorList((cursor) => authed((token) => api.statement(token, cursor, month)), `statement${month && `:${month}`}`, version);
  const firstLoad = list.loading && list.items.length === 0;

  useEffect(() => lightUp(3), []);

  // The browser offers the page's title as the name of the PDF.
  useEffect(() => {
    if (!paper) return;
    const title = document.title;
    const done = () => setPaper(null);
    document.title = `FinCore statement, ${period}`;
    window.addEventListener('afterprint', done);
    window.print();
    return () => {
      window.removeEventListener('afterprint', done);
      document.title = title;
    };
  }, [paper]);

  /** Every entry of the period, oldest first, whatever part of it is on screen. */
  async function readAll(use: (entries: StatementEntry[]) => void) {
    setBusy(true);
    setError(null);
    try {
      const entries: StatementEntry[] = [];
      let cursor: string | null = null;
      do {
        const at: string | null = cursor;
        const page: CursorPage<StatementEntry> = await authed((token) => api.statement(token, at, month, 100));
        entries.push(...page.content);
        cursor = page.nextCursor;
      } while (cursor);
      use(entries.reverse());
    } catch (caught) {
      setError(caught instanceof ApiError ? caught : new ApiError(0, 'UNKNOWN', String(caught)));
    } finally {
      setBusy(false);
    }
  }

  function download(entries: StatementEntry[]) {
    const link = document.createElement('a');
    link.href = URL.createObjectURL(new Blob([csvOf(entries)], { type: 'text/csv' }));
    link.download = `fincore-statement-${month || 'all'}.csv`;
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 1000);
  }

  const nothing = busy || list.items.length === 0;

  return (
    <div className="page">
      <p className="text-2">Every ledger entry of your wallet, in {currency}, with the balance right after each one.</p>
      <div className="save">
        <div className="field">
          <label htmlFor="month">Month</label>
          <select id="month" value={month} onChange={(e) => {
            setMonth(e.target.value);
            setError(null);
          }}>
            <option value="">All months</option>
            {lastMonths(12).map((m) => <option key={m} value={m}>{monthName(m)}</option>)}
          </select>
          <ChevronDown size={20} aria-hidden="true" />
        </div>
        <button type="button" className="button button-secondary" disabled={nothing} onClick={() => readAll(setPaper)}>Save as PDF</button>
        <button type="button" className="button button-secondary" disabled={nothing} onClick={() => readAll(download)}>Spreadsheet</button>
      </div>
      <ErrorNotice error={error} />
      {paper && <PaperStatement entries={paper} period={period} email={session.email} currency={currency} />}
      <section className="panel">
        <div className="pb-cols" aria-hidden="true">
          <span>Date</span>
          <span>Entry</span>
          <span className="num">Paid out</span>
          <span className="num">Received</span>
          <span className="num">Balance</span>
        </div>
        {firstLoad && <SkeletonRows rows={6} />}
        {!list.loading && !list.error && list.items.length === 0 && (
          <EmptyState icon={FileText} title={month ? `Nothing in ${period}` : 'Nothing on the books yet'} text="Each completed payment adds a line here." />
        )}
        {list.items.length > 0 && (
          <ol className="pb-rows">
            {list.items.map((e) => {
              const out = e.direction === 'DEBIT';
              return (
                <li key={e.entryId}>
                  <div className="pb-row">
                    <span className="pb-date">{formatShortDate(e.createdAt)}</span>
                    <span className="pb-title">
                      {out ? 'Money out' : 'Money in'} <span className="text-2 mono">#{e.transactionId}</span>
                      {e.remarks && <span className="pb-note">{e.remarks}</span>}
                    </span>
                    <span className="pb-out num">{out && (<><span className="sr">Paid out </span>{formatNumber(e.amount)}</>)}</span>
                    <span className="pb-in num">{!out && (<><span className="sr">Received </span>{formatNumber(e.amount)}</>)}</span>
                    <span className="pb-bal num"><span className="sr">Balance after </span>{formatNumber(e.balanceAfter)}</span>
                  </div>
                </li>
              );
            })}
          </ol>
        )}
        <ErrorNotice error={list.error} />
        {!firstLoad && <LoadMore list={list} />}
      </section>
    </div>
  );
}
