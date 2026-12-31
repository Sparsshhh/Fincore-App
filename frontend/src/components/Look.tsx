import { Moon, Square, Sun } from 'lucide-react';
import { toggleDark, toggleMirror, useDark, useMirror } from '../theme';

/** The light behind every page: one soft pair per wallet card, and the pair of the card in front is lit. */
export function Ambient() {
  return (
    <div className="ambient" aria-hidden="true">
      <i />
      <i />
      <i />
      <i />
    </div>
  );
}

/** Two small round switches: light or dark, mirror or plain. */
export function LookButtons() {
  const dark = useDark();
  const mirror = useMirror();
  return (
    <>
      <button type="button" className="round" aria-label="Dark mode" title="Dark mode" aria-pressed={dark} onClick={(e) => toggleDark(e.currentTarget)}>
        <Sun size={20} aria-hidden="true" />
        <Moon size={20} aria-hidden="true" />
      </button>
      <button type="button" className="round" aria-label="Mirror effect" title="Mirror effect" aria-pressed={mirror} onClick={toggleMirror}>
        <Square size={20} aria-hidden="true" />
        <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true">
          <rect x="3" y="3" width="18" height="18" rx="3" />
          <path d="m8 14 6-6m-3 9 6-6" />
        </svg>
      </button>
    </>
  );
}
