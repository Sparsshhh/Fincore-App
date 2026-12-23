import { useSyncExternalStore } from 'react';
import DotGrid from './reactbits/DotGrid';

const DARK = '(prefers-color-scheme: dark)';

function watchTheme(changed: () => void) {
  const query = window.matchMedia(DARK);
  query.addEventListener('change', changed);
  return () => query.removeEventListener('change', changed);
}

/** The dot grid behind sign-in, like ruled ledger paper, drawn in the theme's own colours. */
export function AuthBackdrop() {
  useSyncExternalStore(watchTheme, () => window.matchMedia(DARK).matches); // the canvas needs new colours with the theme
  const token = (name: string) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  return (
    <div className="auth-backdrop" aria-hidden="true">
      <DotGrid dotSize={3} gap={20} baseColor={token('--border-strong')} activeColor={token('--accent')} />
    </div>
  );
}
