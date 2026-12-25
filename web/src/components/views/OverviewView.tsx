'use client';
import Link from 'next/link';
import { useMemo } from 'react';
import { useApi, query } from '@/lib/api';
import type { Overview, PointCollection } from '@/lib/types';
import { fmt, ago, dateShort, plural } from '@/lib/format';
import { colorFor, BRAND } from '@/lib/palette';
import { useCan, useMe } from '@/lib/me';
import Kpi from '../Kpi';
import FilterBar from '../FilterBar';
import { useFilters } from '../useFilters';
import { StackedMonthly, SimpleBars, Empty } from '../Charts';
import SurveyMap from '../SurveyMap';

export default function OverviewView() {
  const [filters, setFilters] = useFilters();
  const can = useCan();
  const label = useMe()?.unitLabel ?? 'Area';
  const q = query({ from: filters.from, to: filters.to, unit: filters.unit, entity: filters.entity });
  const { data, error, isLoading } = useApi<Overview>(`/overview${q}`);
  const { data: points } = useApi<PointCollection>(can('map:read') ? `/map/points${query({ from: filters.from, to: filters.to, unit: filters.unit, entity: filters.entity, limit: 3000 })}` : null);

  const names = useMemo(() => Object.fromEntries((data?.surveys ?? []).map(s => [s.uid, s.name])), [data]);
  const colors = useMemo(() => {
    const order = [...(data?.surveys ?? [])].sort((a, b) => b.responses - a.responses);
    return Object.fromEntries(order.map((s, i) => [s.uid, colorFor(i)]));
  }, [data]);

  return (
    <>
      <div className="pagehead">
        <div>
          <h1>Data collection overview</h1>
          <p>Progress of surveys across {plural(label).toLowerCase()}</p>
        </div>
        <FilterBar filters={filters} onChange={setFilters} />
      </div>
      {error && <div className="error">{error.message}</div>}
      {isLoading && <div className="empty">Loading…</div>}
      {data && (
        <>
          <div className="grid kpis">
            <Kpi label="Surveys" value={fmt(data.kpis.surveys)} sub={`${fmt(data.kpis.activeSurveys)} deployed`} accent={BRAND.brown} />
            <Kpi label="Responses" value={fmt(data.kpis.responses)} sub={filters.preset === 'all' ? 'all time' : 'in selected period'} />
            {data.kpis.consentSurveys > 0 && (
              <Kpi label="Without consent" value={fmt(data.kpis.noConsent)} accent="#A33A2A"
                   sub={`in ${fmt(data.kpis.consentSurveys)} survey${data.kpis.consentSurveys === 1 ? '' : 's'} that ask`} />
            )}
            <Kpi label="This month" value={fmt(data.kpis.responsesThisMonth)} accent={BRAND.green} />
            <Kpi label="Last 30 days" value={fmt(data.kpis.responsesLast30Days)} accent={BRAND.green} />
            <Kpi label={`${plural(label)} reporting`} value={fmt(data.kpis.unitsReporting)}
                 sub={data.kpis.unitsTotal ? `of ${fmt(data.kpis.unitsTotal)}` : undefined} accent="#2F5D7C" />
            <Kpi label="Last sync" value={<span style={{ fontSize: 18 }}>{ago(data.kpis.lastSyncAt)}</span>}
                 sub={data.kpis.lastSubmissionAt ? `latest response ${ago(data.kpis.lastSubmissionAt)}` : undefined} accent="#9A4A2A" />
          </div>

          <div className="grid two">
            <div className="card">
              <h2>Responses per month, by survey</h2>
              <StackedMonthly rows={data.monthly} names={names} colors={colors} />
            </div>
            <div className="card">
              <h2>Responses by year</h2>
              <SimpleBars data={data.yearly.map(y => ({ year: String(y.year), count: y.count }))} x="year" y="count" color={BRAND.brown} />
            </div>
          </div>

          <div className="grid half" style={{ marginTop: 14 }}>
            <div className="card">
              <div className="cardhead"><h2>Survey progress</h2><Link href="/surveys" className="small">All surveys →</Link></div>
              <SurveyProgressTable surveys={data.surveys} colors={colors} />
            </div>
            <div className="card">
              <h2>Responses by {label.toLowerCase()}</h2>
              <SimpleBars data={data.byUnit} x="name" y="count" horizontal color={BRAND.green} />
            </div>
          </div>

          {can('map:read') && (
            <div className="card" style={{ marginTop: 14 }}>
              <div className="cardhead"><h2>Where responses were collected</h2><Link href="/map" className="small">Open map →</Link></div>
              <SurveyMap data={points} colors={colors} />
            </div>
          )}
        </>
      )}
    </>
  );
}

export function SurveyProgressTable({ surveys, colors }: { surveys: Overview['surveys']; colors: Record<string, string> }) {
  if (!surveys.length) return <Empty text="No surveys synced yet." />;
  const rows = [...surveys].sort((a, b) => b.responses - a.responses);
  const max = Math.max(1, ...rows.map(r => r.responses));
  return (
    <table className="data">
      <thead><tr><th>Survey</th><th className="num">Responses</th><th className="num">30 days</th><th>Progress</th><th>Latest</th></tr></thead>
      <tbody>
        {rows.map(s => {
          const pct = s.target ? Math.min(100, (s.responses / s.target) * 100) : (s.responses / max) * 100;
          return (
            <tr key={s.uid}>
              <td><span className="dot" style={{ background: colors[s.uid], marginRight: 8 }} /><Link href={`/surveys/${s.uid}`}>{s.name}</Link>
                {s.restricted && <span className="badge red" style={{ marginLeft: 6 }}>restricted</span>}</td>
              <td className="num">{fmt(s.responses)}
                {s.noConsent > 0 && <div className="small" style={{ color: 'var(--danger)' }}>{fmt(s.noConsent)} without consent</div>}</td>
              <td className="num">{fmt(s.last30Days)}</td>
              <td title={s.target ? `${fmt(s.responses)} of target ${fmt(s.target)}` : 'Relative to the largest survey (no target set)'}>
                <div className="bar"><i style={{ width: `${pct}%`, background: s.target ? BRAND.green : BRAND.ochre }} /></div>
                <span className="small muted">{s.target ? `${Math.round(pct)}% of ${fmt(s.target)}` : 'no target'}</span>
              </td>
              <td className="small">{dateShort(s.lastSubmissionAt)}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
