'use client';
import { useMemo, useState } from 'react';
import { useApi, query } from '@/lib/api';
import type { PointCollection, SurveySummary } from '@/lib/types';
import { fmt } from '@/lib/format';
import { colorFor } from '@/lib/palette';
import FilterBar from '../FilterBar';
import { useFilters } from '../useFilters';
import SurveyMap from '../SurveyMap';

export default function MapView() {
  const [filters, setFilters] = useFilters();
  const { data: surveys } = useApi<SurveySummary[]>('/surveys');
  const [off, setOff] = useState<string[]>([]);
  const selected = (surveys ?? []).filter(s => !off.includes(s.uid)).map(s => s.uid);
  const allOn = surveys && selected.length === surveys.length;
  const { data, isLoading } = useApi<PointCollection>(surveys
    ? `/map/points${query({ surveys: allOn ? undefined : selected.length ? selected : ['none'], from: filters.from, to: filters.to, unit: filters.unit, entity: filters.entity, limit: 10000 })}`
    : null);
  const colors = useMemo(() => Object.fromEntries((surveys ?? []).map((s, i) => [s.uid, colorFor(i)])), [surveys]);
  const counts = useMemo(() => {
    const c: Record<string, number> = {};
    data?.features.forEach(f => (c[f.properties.survey] = (c[f.properties.survey] ?? 0) + 1));
    return c;
  }, [data]);

  return (
    <>
      <div className="pagehead">
        <div><h1>Map of responses</h1><p>{isLoading ? 'Loading…' : `${fmt(data?.features.length ?? 0)} responses with a location`}
          {data?.truncated && ' (showing the latest 10,000)'}</p></div>
        <FilterBar filters={filters} onChange={setFilters} />
      </div>
      <div className="grid" style={{ gridTemplateColumns: '260px 1fr' }}>
        <div className="card">
          <div className="cardhead"><h2>Surveys</h2>
            <button className="chip" onClick={() => setOff(allOn ? (surveys ?? []).map(s => s.uid) : [])}>{allOn ? 'None' : 'All'}</button>
          </div>
          <div className="legend">
            {surveys?.map(s => (
              <label key={s.uid}>
                <input type="checkbox" checked={!off.includes(s.uid)} onChange={() => setOff(o => (o.includes(s.uid) ? o.filter(x => x !== s.uid) : [...o, s.uid]))} />
                <span className="dot" style={{ background: colors[s.uid] }} />
                <span style={{ flex: 1 }}>{s.name}</span>
                <span className="small muted">{fmt(counts[s.uid] ?? 0)}</span>
              </label>
            ))}
          </div>
          <p className="small muted" style={{ marginTop: 14 }}>Personal and sensitive locations are generalised to about 5 km unless you are allowed to see them.</p>
          {!!data?.aggregateOnlySurveys && <p className="small muted">{data.aggregateOnlySurveys} survey(s) are not mapped: you can only see their totals.</p>}
        </div>
        <div className="card" style={{ padding: 8 }}>
          <SurveyMap data={data} colors={colors} tall />
        </div>
      </div>
    </>
  );
}
