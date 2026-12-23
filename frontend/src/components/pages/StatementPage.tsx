import { FileText } from 'lucide-react';
import { api } from '../../api';
import { useCursorList } from '../../hooks';
import { formatNumber, formatShortDate } from '../../money';
import { useSession } from '../../session';
import { ErrorNotice } from '../ErrorNotice';
import { LoadMore } from '../LoadMore';
import { EmptyState, PageHeader, SkeletonRows } from '../ui';

/** The wallet's ledger as a passbook: every entry with money paid out and received in their own columns and the balance after it. */
export function StatementPage({ currency }: { currency: string }) {
  const { session, authed, version } = useSession();
  const list = useCursorList((cursor) => authed(api.statement(session.token, cursor)), String(version));
  const firstLoad = list.loading && list.items.length === 0;

  return (
    <div className="page">
      <PageHeader title="Statement" subtitle={`Every ledger entry of your wallet, in ${currency}, with the balance right after each one.`} />
      <section className="passbook">
        <div className="pb-cols" aria-hidden="true">
          <span>Date</span>
          <span>Entry</span>
          <span className="num">Paid out</span>
          <span className="num">Received</span>
          <span className="num">Balance</span>
        </div>
        {firstLoad && <SkeletonRows rows={6} />}
        {!list.loading && !list.error && list.items.length === 0 && (
          <EmptyState icon={FileText} title="Nothing on the books yet" text="Each completed payment adds a line here." />
        )}
        {list.items.length > 0 && (
          <ol className="pb-rows">
            {list.items.map((e) => {
              const out = e.direction === 'DEBIT';
              return (
                <li key={e.entryId}>
                  <div className="pb-row pb-static">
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
