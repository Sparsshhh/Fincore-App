import { Inbox } from 'lucide-react';
import { useState } from 'react';
import { api, type Transaction, type TransactionType } from '../../api';
import { groupByDay } from '../../activity';
import { useCursorList } from '../../hooks';
import { useSession } from '../../session';
import { ErrorNotice } from '../ErrorNotice';
import { LoadMore } from '../LoadMore';
import { TransactionDialog, TransactionRow } from '../TransactionList';
import { EmptyState, PageHeader, SkeletonRows } from '../ui';

const FILTERS: { label: string; value: TransactionType | null }[] = [
  { label: 'All', value: null },
  { label: 'Transfers', value: 'TRANSFER' },
  { label: 'Added', value: 'DEPOSIT' },
  { label: 'Withdrawn', value: 'WITHDRAWAL' },
];

/** Every movement the user took part in, newest first and grouped by day, including refused ones. */
export function ActivityPage() {
  const { session, authed, version } = useSession();
  const [type, setType] = useState<TransactionType | null>(null);
  const [selected, setSelected] = useState<Transaction | null>(null);
  const list = useCursorList((cursor) => authed(api.history(session.token, cursor, type)), `${version}:${type ?? 'ALL'}`);
  const firstLoad = list.loading && list.items.length === 0;

  return (
    <div className="page">
      <PageHeader
        title="Activity"
        subtitle="Every payment in and out of your wallet. Select one for its details."
        action={
          <div className="segmented" role="group" aria-label="Show">
            {FILTERS.map((filter) => (
              <button
                key={filter.label}
                type="button"
                className="segment"
                aria-pressed={filter.value === type}
                onClick={() => setType(filter.value)}
              >
                {filter.label}
              </button>
            ))}
          </div>
        }
      />

      <section className="card list-card">
        {firstLoad && <SkeletonRows rows={6} />}
        {!list.loading && !list.error && list.items.length === 0 && (
          <EmptyState icon={Inbox} title="Nothing here yet" text="Payments you send, receive, add or withdraw appear here." />
        )}
        {groupByDay(list.items).map((group) => (
          <div key={group.label} className="day">
            <h2 className="day-label">{group.label}</h2>
            <ul className="tx-list">
              {group.items.map((t) => (
                <TransactionRow key={t.id} transaction={t} onSelect={setSelected} />
              ))}
            </ul>
          </div>
        ))}
        <ErrorNotice error={list.error} />
        {!firstLoad && <LoadMore list={list} />}
      </section>

      <TransactionDialog transaction={selected} onClose={() => setSelected(null)} />
    </div>
  );
}
