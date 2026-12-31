import { type CursorList } from '../hooks';

/** The footer of a cursor list: a quiet note while a page loads, then "Load more" while more pages exist. */
export function LoadMore<T>({ list }: { list: CursorList<T> }) {
  if (list.loading && !list.hasMore) return null; // a list already on screen is only being checked again
  if (list.loading) return <p className="list-foot text-2 small">Loading…</p>;
  if (list.error) {
    return (
      <div className="list-foot">
        <button type="button" className="button button-secondary" onClick={list.items.length ? list.loadMore : list.reload}>
          Try again
        </button>
      </div>
    );
  }
  if (!list.hasMore) return null;
  return (
    <div className="list-foot">
      <button type="button" className="button button-secondary" onClick={list.loadMore}>
        Load more
      </button>
    </div>
  );
}
