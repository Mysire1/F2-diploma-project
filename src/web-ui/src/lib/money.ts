const GROUPING = /\B(?=(\d{3})+(?!\d))/g;

export function formatMinor(minor: number): string {
  const negative = minor < 0;
  const absolute = Math.abs(minor);
  const whole = Math.trunc(absolute / 100).toString().replace(GROUPING, '\u00a0');
  const fraction = (absolute % 100).toString().padStart(2, '0');
  return `${negative ? '-' : ''}${whole},${fraction}\u00a0грн`;
}

export function parseMinor(text: string): number | null {
  const match = /^(\d{1,12})(?:[.,](\d{1,2}))?$/.exec(text.replace(/\s/g, ''));
  if (!match) {
    return null;
  }
  const whole = Number(match[1]);
  const fraction = Number((match[2] ?? '').padEnd(2, '0'));
  const minor = whole * 100 + fraction;
  return Number.isSafeInteger(minor) ? minor : null;
}

export function minorToInput(minor: number): string {
  const fraction = minor % 100;
  return `${Math.trunc(minor / 100)}${fraction ? `,${fraction.toString().padStart(2, '0')}` : ''}`;
}

export function formatBp(bp: number): string {
  return `${(bp / 100).toFixed(2).replace('.', ',')}\u00a0%`;
}
