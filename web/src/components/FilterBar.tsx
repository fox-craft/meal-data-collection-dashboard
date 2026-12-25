'use client';
import { useApi } from '@/lib/api';
import { useMe } from '@/lib/me';
import { plural } from '@/lib/format';
import type { EntityRef, Unit } from '@/lib/types';
import type { Filters } from './useFilters';

type Props = { filters: Filters; onChange: (p: Partial<Filters>) => void; dates?: boolean; entities?: boolean };

export default function FilterBar({ filters, onChange, dates = true, entities = true }: Props) {
  const me = useMe();
  const { data: units } = useApi<Unit[]>('/units');
  const { data: owners } = useApi<EntityRef[]>(entities ? '/entities' : null);
  const y = new Date().getFullYear();
  const presets = [['all', 'All time'], ['this-year', 'This year'], ['last-12', 'Last 12 months'], ['last-90', 'Last 90 days'],
    [String(y - 1), String(y - 1)], ['custom', 'Custom…']];
  const label = me?.unitLabel ?? 'Area';
  return (
    <div className="filters">
      {owners && owners.length > 1 && (
        <select aria-label="Entity" value={filters.entity ?? ''} onChange={e => onChange({ entity: e.target.value })}>
          <option value="">All entities</option>
          {owners.map(o => <option key={o.id} value={o.id}>{o.name}</option>)}
        </select>
      )}
      {dates && (
        <select aria-label="Period" value={filters.preset} onChange={e => onChange({ preset: e.target.value })}>
          {presets.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
        </select>
      )}
      {dates && filters.preset === 'custom' && (
        <>
          <input type="date" aria-label="From" value={filters.from ?? ''} max={filters.to} onChange={e => onChange({ from: e.target.value })} />
          <input type="date" aria-label="To" value={filters.to ?? ''} min={filters.from} onChange={e => onChange({ to: e.target.value })} />
        </>
      )}
      {me?.unit ? (
        <span className="badge">{me.unitName ?? me.unit}</span>
      ) : units && units.length > 0 ? (
        <select aria-label={label} value={filters.unit ?? ''} onChange={e => onChange({ unit: e.target.value })}>
          <option value="">All {plural(label).toLowerCase()}</option>
          {units.map(c => <option key={c.code} value={c.code}>{c.name}</option>)}
        </select>
      ) : null}
    </div>
  );
}
