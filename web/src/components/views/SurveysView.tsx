'use client';
import Link from 'next/link';
import { useApi, query } from '@/lib/api';
import type { SurveySummary } from '@/lib/types';
import { fmt, ago, plural } from '@/lib/format';
import { useFilters } from '../useFilters';
import { useMe } from '@/lib/me';
import FilterBar from '../FilterBar';

export default function SurveysView() {
  const [filters, setFilters] = useFilters();
  const label = useMe()?.unitLabel ?? 'Area';
  const { data, error } = useApi<SurveySummary[]>(`/surveys${query({ unit: filters.unit, entity: filters.entity })}`);
  const manyEntities = new Set(data?.map(s => s.entityId)).size > 1;
  return (
    <>
      <div className="pagehead">
        <div><h1>Surveys</h1><p>Each survey has its own dashboard</p></div>
        <FilterBar filters={filters} onChange={setFilters} dates={false} />
      </div>
      {error && <div className="error">{error.message}</div>}
      <div className="grid three">
        {data?.map(s => (
          <Link key={s.uid} href={`/surveys/${s.uid}`} className="card" style={{ color: 'inherit', textDecoration: 'none' }}>
            <div className="cardhead">
              <h2 style={{ margin: 0 }}>{s.name}</h2>
              {s.deploymentActive ? <span className="badge green">deployed</span> : <span className="badge grey">not deployed</span>}
            </div>
            <div className="small muted" style={{ marginBottom: 10 }}>
              {manyEntities && `${s.entityName} · `}{s.formId ?? s.uid}{s.restricted && ' · restricted'}{s.aggregateOnly && ' · totals only'}
            </div>
            <div className="grid" style={{ gridTemplateColumns: 'repeat(3, 1fr)', gap: 8 }}>
              <Stat label="Responses" value={fmt(s.responses)} />
              <Stat label="This month" value={fmt(s.thisMonth)} />
              <Stat label={plural(label)} value={fmt(s.unitsReporting)} />
            </div>
            {s.noConsent > 0 && <div className="small" style={{ color: 'var(--danger)', marginTop: 8 }}>{fmt(s.noConsent)} responses without consent</div>}
            {s.target ? (
              <div style={{ marginTop: 10 }}>
                <div className="bar"><i style={{ width: `${Math.min(100, (s.responses / s.target) * 100)}%` }} /></div>
                <span className="small muted">{Math.round((s.responses / s.target) * 100)}% of target {fmt(s.target)}</span>
              </div>
            ) : null}
            <div className="small muted" style={{ marginTop: 10 }}>Latest response {ago(s.lastSubmissionAt)} · synced {ago(s.lastSyncedAt)}</div>
          </Link>
        ))}
      </div>
      {data && !data.length && <div className="card empty">No surveys yet. An administrator can add a source and run a sync.</div>}
    </>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return <div><div className="small muted">{label}</div><div style={{ fontSize: 20, fontWeight: 700 }}>{value}</div></div>;
}
