import { Inbox, Search } from 'lucide-react';
import { useEffect, useState } from 'react';
import { api, type Transaction, type TransactionType } from '../../api';
import { displayName, groupByDay, recentRecipients } from '../../activity';
import { useCursorList } from '../../hooks';
import { useSession } from '../../session';
import { lightUp } from '../../theme';
import { ErrorNotice } from '../ErrorNotice';
import { LoadMore } from '../LoadMore';
import { TransactionDialog, TransactionRow } from '../TransactionList';
import { EmptyState, SkeletonRows } from '../ui';

const FILTERS: { label: string; value: TransactionType | null }[] = [
  { label: 'All', value: null },
  { label: 'Transfers', value: 'TRANSFER' },
  { label: 'Added', value: 'DEPOSIT' },
  { label: 'Withdrawn', value: 'WITHDRAWAL' },
];

/** Every movement the user took part in, newest first and grouped by day, including refused ones. */
export function ActivityPage() {
  const { authed, version, pay } = useSession();
  const [type, setType] = useState<TransactionType | null>(null);
  const [selected, setSelected] = useState<Transaction | null>(null);
  const [typed, setTyped] = useState('');
  const [search, setSearch] = useState('');
  const list = useCursorList(
    (cursor) => authed((token) => api.history(token, cursor, type, search)),
    `activity:${type ?? 'ALL'}${search && `:${search}`}`,
    version,
  );
  const firstLoad = list.loading && list.items.length === 0;
  const friends = recentRecipients(list.items);

  useEffect(() => lightUp(0), []);

  // Asks once the typing pauses, not for every letter.
  useEffect(() => {
    const timer = setTimeout(() => setSearch(typed.trim()), 300);
    return () => clearTimeout(timer);
  }, [typed]);

  return (
    <div className="page">
      <div className="field search">
        <label htmlFor="search" className="sr">Search payments</label>
        <Search size={20} aria-hidden="true" />
        <input id="search" type="search" autoComplete="off" maxLength={140} placeholder="Person, note or amount" value={typed} onChange={(e) => setTyped(e.target.value)} />
      </div>

      <div className="segmented" role="group" aria-label="Show">
        {FILTERS.map((filter) => (
          <button key={filter.label} type="button" className="segment" aria-pressed={filter.value === type} onClick={() => setType(filter.value)}>
            {filter.label}
          </button>
        ))}
      </div>

      {!search && friends.length > 0 && (
        <div className="friends" role="group" aria-label="Pay a recent recipient">
          {friends.map((email) => (
            <button key={email} type="button" className="friend" title={email} onClick={() => pay(email)}>
              <span className="friend-face" aria-hidden="true">{displayName(email).charAt(0)}</span>
              <span className="friend-name">{displayName(email)}</span>
              <span className="sr">, pay {email}</span>
            </button>
          ))}
        </div>
      )}

      <section className="panel">
        {firstLoad && <SkeletonRows rows={6} />}
        {!list.loading && !list.error && list.items.length === 0 && (
          search
            ? <EmptyState icon={Search} title="No match" text="Try part of an email address, a word from the note, or the exact amount." />
            : <EmptyState icon={Inbox} title="Quiet in here" text="Payments you send, receive, add or withdraw appear here." />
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
