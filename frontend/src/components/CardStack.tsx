import { useEffect, useRef, useState, type CSSProperties, type PointerEvent, type ReactNode } from 'react';

export interface StackCard {
  title: string;
  /** The short figure beside the title, shown while the card is behind another one. */
  aside: string;
  body: ReactNode;
}

const LIFT_MS = 190;

/**
 * The wallet's cards. Tapping one lifts it out and drops it in front; the others close the gap. The movement is CSS
 * transitions, so a second tap takes over from wherever the cards are, and nothing runs while they are still.
 */
export function CardStack({ cards, front, onPick }: { cards: StackCard[]; front: number; onPick: (card: number) => void }) {
  const inOrder = (order: number[]) => [...order.filter((card) => card !== front), front];
  const [order, setOrder] = useState(() => inOrder(cards.map((_, card) => card)));
  const stack = useRef<HTMLDivElement>(null);
  const settled = order.at(-1) === front;

  useEffect(() => {
    if (settled) return;
    const timer = setTimeout(() => setOrder(inOrder), LIFT_MS);
    return () => clearTimeout(timer);
  }, [front, settled]);

  // The shine follows the mouse, and the front card leans towards it. Measured on the stack, which does not lean itself.
  function shine(event: PointerEvent<HTMLElement>) {
    if (event.pointerType !== 'mouse' || !stack.current) return;
    const box = stack.current.getBoundingClientRect();
    const card = event.currentTarget;
    const x = (event.clientX - box.left) / box.width;
    const y = (event.clientY - box.top - card.offsetTop) / card.offsetHeight;
    card.style.setProperty('--x', String(x));
    card.style.setProperty('--y', String(y));
  }

  function rest(event: PointerEvent<HTMLElement>) {
    event.currentTarget.style.removeProperty('--x');
    event.currentTarget.style.removeProperty('--y');
  }

  return (
    <div className="stack" ref={stack} role="group" aria-label="Your cards">
      {cards.map(({ title, aside, body }, card) => {
        const slot = order.indexOf(card);
        const isFront = slot === cards.length - 1;
        return (
          <section
            key={title}
            className={`wallet-card${isFront ? ' is-front' : ''}${card === front && !isFront ? ' is-lifted' : ''}`}
            data-card={card}
            style={{ '--slot': slot } as CSSProperties}
            onPointerMove={shine}
            onPointerLeave={rest}
          >
            <button type="button" className="wallet-top" aria-pressed={card === front} onClick={() => onPick(card)}>
              <span>{title}</span>
              <span className="wallet-aside">{aside}</span>
            </button>
            <div className="wallet-body" inert={!isFront}>{body}</div>
          </section>
        );
      })}
    </div>
  );
}
