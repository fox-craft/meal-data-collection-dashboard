import { useRouter, useSearchParams, usePathname } from 'next/navigation';
import { useCallback } from 'react';

export type Filters = { from?: string; to?: string; unit?: string; entity?: string; preset: string };

/** The calendar date on the user's clock (toISOString would give the UTC date, a day off around midnight). */
const iso = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

/** Date presets resolved to an exact, inclusive from/to. Filters live in the URL so views can be shared. */
export function resolvePreset(preset: string, now = new Date()): { from?: string; to?: string } {
  const y = now.getFullYear(), m = now.getMonth(), d = now.getDate();
  const today = iso(now);
  if (preset === 'this-year') return { from: `${y}-01-01`, to: today };
  if (preset === 'last-12') return { from: iso(new Date(y - 1, m, d + 1)), to: today };
  if (preset === 'last-90') return { from: iso(new Date(y, m, d - 89)), to: today };
  if (/^\d{4}$/.test(preset)) return { from: `${preset}-01-01`, to: `${preset}-12-31` };
  return {};
}

export function useFilters(): [Filters, (patch: Partial<Filters>) => void] {
  const sp = useSearchParams();
  const router = useRouter();
  const path = usePathname();
  const preset = sp.get('preset') ?? 'all';
  const custom = preset === 'custom';
  const range = custom ? { from: sp.get('from') ?? undefined, to: sp.get('to') ?? undefined } : resolvePreset(preset);
  const filters: Filters = { preset, ...range, unit: sp.get('unit') ?? undefined, entity: sp.get('entity') ?? undefined };

  const set = useCallback((patch: Partial<Filters>) => {
    const q = new URLSearchParams(sp.toString());
    Object.entries(patch).forEach(([k, v]) => (v ? q.set(k, v) : q.delete(k)));
    if (patch.preset && patch.preset !== 'custom') { q.delete('from'); q.delete('to'); }
    router.replace(`${path}?${q.toString()}`, { scroll: false });
  }, [sp, router, path]);
  return [filters, set];
}
