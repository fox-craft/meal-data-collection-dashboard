'use client';
import Link from 'next/link';
import { useMemo, useState } from 'react';
import { useApi, query } from '@/lib/api';
import type { SurveyDashboard, PointCollection, SubmissionPage } from '@/lib/types';
import { fmt, ago, dateShort, metricValue, pretty, plural } from '@/lib/format';
import SubmissionDetail from '../SubmissionDetail';
import { ConsentBadge } from '../ConsentBadge';
import { BRAND, colorFor } from '@/lib/palette';
import { useCan, useMe } from '@/lib/me';
import Kpi from '../Kpi';
import FilterBar from '../FilterBar';
import { useFilters } from '../useFilters';
import { MonthlyBars, YearComparison, SimpleBars, DailyArea, Empty } from '../Charts';
import SurveyMap from '../SurveyMap';

export default function SurveyView({ uid }: { uid: string }) {
  const [filters, setFilters] = useFilters();
  const can = useCan();
  const label = useMe()?.unitLabel ?? 'Area';
  const q = query({ from: filters.from, to: filters.to, unit: filters.unit });
  const { data, error, isLoading } = useApi<SurveyDashboard>(`/surveys/${uid}/dashboard${q}`);
  const { data: points } = useApi<PointCollection>(can('map:read') && data?.survey.canViewSubmissions ? `/map/points${query({ surveys: uid, from: filters.from, to: filters.to, unit: filters.unit })}` : null);
  const [series, setSeries] = useState('responses');
  const [cumulative, setCumulative] = useState(false);

  const responses = useMemo(() => (data?.responsesMonthly ?? []).map(r => ({ period: r.period, value: r.count })), [data]);
  const chosen = data?.metrics.find(m => m.key === series);
  const seriesData = chosen ? chosen.monthly.map(m => ({ period: m.period, value: Number(m.value) })) : responses;
  const seriesFmt = (n: number) => (chosen ? metricValue(n, chosen.unit, chosen.kind) : fmt(n));

  if (error) return <div className="error">{error.status === 404 ? 'Survey not found or not available to you.' : error.message}</div>;
  if (isLoading || !data) return <div className="empty">Loading…</div>;
  const s = data.survey;

  return (
    <>
      <div className="pagehead">
        <div>
          <div className="small"><Link href="/surveys">Surveys</Link> /</div>
          <h1>{s.name}</h1>
          <p>
            {s.formId ?? s.uid} · {s.deploymentActive ? <span className="badge green">deployed</span> : <span className="badge grey">not deployed</span>}
            {s.restricted && <span className="badge red" style={{ marginLeft: 6 }}>restricted</span>}
            {s.aggregateOnly && <span className="badge grey" style={{ marginLeft: 6 }}>totals only</span>}
            {' '}· latest response {ago(s.lastSubmissionAt)} · synced {ago(s.lastSyncedAt)}
          </p>
        </div>
        <FilterBar filters={filters} onChange={setFilters} entities={false} />
      </div>

      <div className="grid kpis">
        <Kpi label="Responses" value={fmt(data.kpis.responses)}
             sub={data.kpis.targetProgress !== null && data.kpis.targetProgress !== undefined ? `${data.kpis.targetProgress}% of target ${fmt(s.target)}` : undefined} accent={BRAND.brown} />
        {s.consentAsked && <Kpi label="Without consent" value={fmt(data.kpis.noConsent)} sub="answered no or not recorded" accent="#A33A2A" />}
        <Kpi label="This month" value={fmt(data.kpis.thisMonth)} accent={BRAND.green} />
        <Kpi label="Last 30 days" value={fmt(data.kpis.last30Days)} accent={BRAND.green} />
        <Kpi label={`${plural(label)} reporting`} value={fmt(data.kpis.unitsReporting)} accent="#2F5D7C" />
        {data.metrics.map((m, i) => (
          <Kpi key={m.key} label={m.label} value={metricValue(m.value, m.unit, m.kind)}
               sub={m.kind === 'SUM' ? 'total in period' : `average of ${fmt(m.n)} responses`} accent={colorFor(i + 1)} />
        ))}
      </div>

      <div className="grid two">
        <div className="card">
          <h2>Responses per month</h2>
          <MonthlyBars data={responses} color={BRAND.ochre} />
        </div>
        <div className="card">
          <h2>Last 90 days</h2>
          <DailyArea data={data.responsesDaily} height={240} />
        </div>
      </div>

      <div className="card" style={{ marginTop: 14 }}>
        <div className="cardhead">
          <h2>Compare years month by month</h2>
          <div className="filters">
            <select value={series} onChange={e => setSeries(e.target.value)} aria-label="Data point">
              <option value="responses">Responses</option>
              {data.metrics.map(m => <option key={m.key} value={m.key}>{m.label}</option>)}
            </select>
            {(!chosen || chosen.kind === 'SUM') && (
              <label className="small"><input type="checkbox" checked={cumulative} onChange={e => setCumulative(e.target.checked)} /> cumulative</label>
            )}
          </div>
        </div>
        <YearComparison data={seriesData} format={seriesFmt} cumulative={cumulative && (!chosen || chosen.kind === 'SUM')} />
      </div>

      <div className="grid half" style={{ marginTop: 14 }}>
        <div className="card">
          <h2>Responses by {label.toLowerCase()}</h2>
          <SimpleBars data={data.byUnit} x="name" y="count" horizontal color={BRAND.green} />
        </div>
        {can('map:read') && s.canViewSubmissions && (
          <div className="card">
            <h2>Response locations</h2>
            {points && !points.features.length ? <Empty text="No responses with a location in this selection" /> : <SurveyMap data={points} colors={{ [uid]: BRAND.ochre }} />}
          </div>
        )}
      </div>

      {data.categories.length > 0 && (
        <>
          <h2 style={{ margin: '22px 0 10px' }}>What the responses say</h2>
          <div className="grid three">
            {data.categories.map((c, i) => {
              const total = c.items.reduce((a, b) => a + b.count, 0);
              return (
                <div className="card" key={c.key}>
                  <div className="cardhead"><h2>{c.label}</h2><span className="small muted">{c.multiple ? 'multiple answers' : `${fmt(total)} answers`}</span></div>
                  <SimpleBars data={c.items.slice(0, 10)} x="label" y="count" horizontal color={colorFor(i)} height={160} />
                  {c.items.length > 10 && <div className="small muted">+ {c.items.length - 10} more categories</div>}
                </div>
              );
            })}
          </div>
        </>
      )}

      {s.canViewSubmissions ? <Submissions key={q} uid={uid} q={q} consentAsked={s.consentAsked} />
        : <p className="card muted" style={{ marginTop: 14 }}>You can see totals for this survey, but not individual submissions.</p>}
    </>
  );
}

function Submissions({ uid, q, consentAsked }: { uid: string; q: string; consentAsked: boolean }) {
  const [page, setPage] = useState(0);
  const [noConsent, setNoConsent] = useState(false);
  const [open, setOpen] = useState<number | null>(null);
  const label = useMe()?.unitLabel ?? 'Area';
  const sep = q ? '&' : '?';
  const { data } = useApi<SubmissionPage>(`/surveys/${uid}/submissions${q}${sep}page=${page}&size=15&noConsent=${noConsent}`);
  if (!data) return null;
  const pages = Math.max(1, Math.ceil(data.total / data.size));
  return (
    <div className="card" style={{ marginTop: 14 }}>
      <div className="cardhead">
        <h2>Latest submissions {data.masked && <span className="badge grey">personal information hidden</span>}</h2>
        <div className="filters small">
          {consentAsked && (
            <label><input type="checkbox" checked={noConsent} onChange={e => { setNoConsent(e.target.checked); setPage(0); }} /> without consent only</label>
          )}
          <button className="btn secondary" disabled={page === 0} onClick={() => setPage(p => p - 1)}>‹</button>
          <span>Page {page + 1} of {pages} · {fmt(data.total)} submissions</span>
          <button className="btn secondary" disabled={page + 1 >= pages} onClick={() => setPage(p => p + 1)}>›</button>
        </div>
      </div>
      <table className="data">
        <thead><tr><th>ID</th><th>Date</th><th>Submitted</th><th>By</th><th>{label}</th><th>Ward</th><th>Location</th><th>Status</th><th /></tr></thead>
        <tbody>
          {data.items.map(r => (
            <tr key={r.id}>
              <td>{r.ref}</td><td>{dateShort(r.eventDate)}</td><td className="small">{ago(r.submittedAt)}</td>
              <td className="small">{r.submittedBy ?? '—'}</td><td>{r.unitName ?? r.unit ?? '—'}</td><td>{pretty(r.ward)}</td>
              <td>{r.hasLocation ? <span className="badge green">GPS</span> : <span className="badge grey">none</span>}</td>
              <td className="small">{r.validationStatus}{' '}{r.consent !== 'YES' && <ConsentBadge consent={r.consent} />}
                {r.missingAtSource && <span className="badge red">not at source</span>}</td>
              <td><button className="chip" onClick={() => setOpen(r.id)}>View</button></td>
            </tr>
          ))}
        </tbody>
      </table>
      {open !== null && <SubmissionDetail uid={uid} id={open} onClose={() => setOpen(null)} />}
    </div>
  );
}
