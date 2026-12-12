import { CircleAlert } from 'lucide-react';
import { ApiError } from '../api';

/** How every error is shown: the server's message, its details, how long to wait, and the request id to quote. */
export function ErrorNotice({ error }: { error: ApiError | null }) {
  if (!error) return null;
  return (
    <div className="notice notice-error" role="alert">
      <CircleAlert size={16} strokeWidth={2} aria-hidden="true" className="notice-icon" />
      <div>
        <p className="notice-title">{error.message}</p>
        {error.details.length > 0 && (
          <ul className="notice-details">
            {error.details.map((detail) => (
              <li key={detail}>{detail}</li>
            ))}
          </ul>
        )}
        {error.retryAfterSeconds !== null && <p className="notice-hint">You can try again in {error.retryAfterSeconds} seconds.</p>}
        {error.requestId && <p className="notice-reference">Reference {error.requestId}</p>}
      </div>
    </div>
  );
}
