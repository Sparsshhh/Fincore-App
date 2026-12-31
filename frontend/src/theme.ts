// The two looks a person can choose, light or dark and mirror or plain. They live on <html> as data-mode and
// data-mirror, where styles.css reads them. Only these two words are ever stored in the browser, never the token.
import { useSyncExternalStore } from 'react';

const root = document.documentElement;
const systemDark = window.matchMedia('(prefers-color-scheme: dark)');
const listeners = new Set<() => void>();

function stored(key: string): string | null {
  try {
    return localStorage.getItem(`fincore-${key}`);
  } catch {
    return null; // storage can be blocked; the system's own setting is used then
  }
}

function store(key: 'mode' | 'mirror', value: string) {
  root.dataset[key] = value;
  try {
    localStorage.setItem(`fincore-${key}`, value);
  } catch {
    // the choice still holds until the page is closed
  }
  listeners.forEach((changed) => changed());
}

const isDark = () => (root.dataset.mode ? root.dataset.mode === 'dark' : systemDark.matches);
const isMirror = () => root.dataset.mirror === 'on';
const reducedMotion = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches;

/** Runs before the first render. Without a stored choice the mode follows the system, also when that changes later. */
export function startTheme() {
  const mode = stored('mode');
  if (mode === 'dark' || mode === 'light') root.dataset.mode = mode;
  const calm = window.matchMedia('(prefers-reduced-transparency: reduce), (prefers-contrast: more)').matches;
  root.dataset.mirror = stored('mirror') ?? (calm ? 'off' : 'on');
}

function subscribe(changed: () => void) {
  listeners.add(changed);
  systemDark.addEventListener('change', changed);
  return () => {
    listeners.delete(changed);
    systemDark.removeEventListener('change', changed);
  };
}

export const useDark = () => useSyncExternalStore(subscribe, isDark);
export const useMirror = () => useSyncExternalStore(subscribe, isMirror);

export const toggleMirror = () => store('mirror', isMirror() ? 'off' : 'on');

/** Switches light and dark; the new one opens as a circle from the button, where the browser can do that. */
export function toggleDark(button: HTMLElement) {
  const change = () => store('mode', isDark() ? 'light' : 'dark');
  if (!document.startViewTransition || reducedMotion()) return change();
  const box = button.getBoundingClientRect();
  const x = box.x + box.width / 2;
  const y = box.y + box.height / 2;
  const radius = Math.hypot(Math.max(x, innerWidth - x), Math.max(y, innerHeight - y));
  document.startViewTransition(change).ready.then(
    () =>
      root.animate(
        { clipPath: [`circle(0 at ${x}px ${y}px)`, `circle(${radius}px at ${x}px ${y}px)`] },
        { duration: 520, easing: 'cubic-bezier(.4, 0, .2, 1)', pseudoElement: '::view-transition-new(root)' },
      ),
    () => undefined, // skipped, for example by a second press: the change itself is already made
  );
}

/** Lights the ambient pair that belongs to a card: 0 cash, 1 people, 2 last 30 days, 3 statement. */
export function lightUp(card: number) {
  root.dataset.lit = String(card);
}
