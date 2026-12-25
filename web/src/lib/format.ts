const nf = new Intl.NumberFormat('en-KE');
const nf1 = new Intl.NumberFormat('en-KE', { maximumFractionDigits: 1 });
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

export const fmt = (n?: number | null) => (n === null || n === undefined ? '—' : nf.format(n));
export const fmt1 = (n?: number | null) => (n === null || n === undefined ? '—' : nf1.format(n));
export const monthLabel = (iso: string) => { const [y, m] = iso.split('-'); return `${MONTHS[+m - 1]} ${y.slice(2)}`; };
export const monthName = (i: number) => MONTHS[i];

export function compact(n: number) {
  if (Math.abs(n) >= 1e9) return `${nf1.format(n / 1e9)}B`;
  if (Math.abs(n) >= 1e6) return `${nf1.format(n / 1e6)}M`;
  if (Math.abs(n) >= 1e4) return `${nf1.format(n / 1e3)}k`;
  return nf.format(n);
}

/** Formats a metric value by unit: KES amounts compact, shares as %, scores to one decimal. */
export function metricValue(v: number | null | undefined, unit?: string | null, kind?: string) {
  if (v === null || v === undefined) return '—';
  if (unit === 'share') return `${nf1.format(v * 100)}%`;
  if (kind === 'PCT_YES' || unit === '%') return `${nf1.format(v)}%`;
  if (unit === 'KES') return `KES ${compact(v)}`;
  if (kind === 'AVG' || kind === 'AVG_POSITIVE') return nf1.format(v);
  return compact(v);
}

export function ago(iso?: string | null) {
  if (!iso) return 'never';
  const d = (Date.now() - new Date(iso).getTime()) / 1000;
  if (d < 90) return 'just now';
  if (d < 3600) return `${Math.round(d / 60)} min ago`;
  if (d < 86400) return `${Math.round(d / 3600)} h ago`;
  if (d < 86400 * 45) { const n = Math.round(d / 86400); return `${n} day${n === 1 ? '' : 's'} ago`; }
  return new Date(iso).toLocaleDateString('en-KE', { day: 'numeric', month: 'short', year: 'numeric' });
}

export const dateShort = (iso?: string | null) =>
  iso ? new Date(iso).toLocaleDateString('en-KE', { day: 'numeric', month: 'short', year: 'numeric' }) : '—';

export const pretty = (code?: string | null) => (code ? code.replace(/_/g, ' ').replace(/\b\w/g, c => c.toUpperCase()) : '—');

export const plural = (word: string) => (/[^aeiou]y$/i.test(word) ? `${word.slice(0, -1)}ies` : `${word}s`);
