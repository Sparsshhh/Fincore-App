import { expect, it } from 'vitest';
import source from './styles.css?raw';

const css = source.replace(/\/\*[\s\S]*?\*\//g, '');
const values = (property: string) => [...css.matchAll(new RegExp(`[{;]\\s*${property}\\s*:\\s*([^;}]+)`, 'g'))].map((m) => m[1]!.trim());

it('uses the four text sizes and nothing else', () => {
  const sizes = values('font-size');
  expect(sizes.length).toBeGreaterThan(0);
  // The key amount may shrink from --text-xl to fit its room.
  expect(sizes.filter((v) => !/^(var\(--text-(s|m|l|xl)\)|min\(var\(--text-xl\), var\(--room\) \/ var\(--ems\)\))$/.test(v))).toEqual([]);
});

it('takes padding, margins and gaps from the 8-point tokens', () => {
  const spaces = values('(?:padding|margin|(?:row-|column-)?gap)(?:-(?:top|right|bottom|left))?');
  expect(spaces.length).toBeGreaterThan(0);
  // Allowed besides the tokens: 0, auto, and calc() with whole rems.
  const offGrid = (v: string) => /\d*\.?\d+(px|em)|\d*\.\d+rem/.test(v.replace(/var\(--[\w-]+\)/g, ''));
  expect(spaces.filter(offGrid)).toEqual([]);
});
