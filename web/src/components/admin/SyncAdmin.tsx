'use client';
import { useEffect, useState } from 'react';
import { api, useApi } from '@/lib/api';
import type { SyncIssue, SyncRun } from '@/lib/types';
import { ago, fmt } from '@/lib/format';
import { useAction } from './useAction';

type Run = SyncRun & { found: SyncIssue[] };

export default function SyncAdmin() {
  const { data, mutate } = useApi<{ running: boolean; runs: SyncRun[] }>('/sync/runs', { refreshInterval: 5000 });
  const [resolved, setResolved] = useState(false);
  const { data: issues, mutate: reload } = useApi<SyncIssue[]>(`/sync/issues?resolved=${resolved}`, { refreshInterval: 15000 });
  const { run, banner } = useAction(() => { mutate(); reload(); });
  // the run this person started: watched until it ends so its problems are shown at once
  const [watch, setWatch] = useState<number | null>(null);
  const [result, setResult] = useState<Run | null>(null);

  useEffect(() => {
    if (watch === null) return;
    const timer = setInterval(async () => {
      const r = await api<Run>(`/sync/runs/${watch}`);
      if (r.status !== 'RUNNING') { setWatch(null); setResult(r); mutate(); reload(); }
    }, 1000);
    return () => clearInterval(timer);
  }, [watch, mutate, reload]);

  const start = (full: boolean) => run(async () => {
    setResult(null);
    const r = await api<{ runId: number }>(`/sync?full=${full}`, { method: 'POST' });
    setWatch(r.runId);
  }, 'Sync started.');

  return (
    <>
      <div className="pagehead">
        <div><h1>Sync and issues</h1><p>New submissions are pulled every 15 minutes, with a full refresh nightly. A sync never deletes stored submissions.</p></div>
        <div className="filters">
          <button className="btn" disabled={data?.running || watch !== null} onClick={() => start(false)}>Sync new data now</button>
          <button className="btn secondary" disabled={data?.running || watch !== null} onClick={() => start(true)}>Full refresh</button>
        </div>
      </div>
      {banner}
      {watch !== null && <div className="card notice">Sync #{watch} is running…</div>}
      {result && (
        <div className={`notice ${result.found.length || result.status !== 'SUCCESS' ? 'error' : 'card'}`} role="alert">
          <b>Sync #{result.id} finished: {result.status.toLowerCase()}.</b> {fmt(result.submissionsFetched)} submissions from {fmt(result.surveysSynced)} surveys.
          {result.found.map(i => <div key={i.id}>{i.severity.toLowerCase()}: {i.message}</div>)}
          {!result.found.length && result.message && <div>{result.message}</div>}
        </div>
      )}

      <div className="card">
        <div className="cardhead">
          <h2>{resolved ? 'Resolved issues' : 'Open issues'}</h2>
          <label className="small"><input type="checkbox" checked={resolved} onChange={e => setResolved(e.target.checked)} /> show resolved</label>
        </div>
        {issues && !issues.length ? <div className="empty">{resolved ? 'Nothing resolved yet.' : 'No open issues.'}</div> : (
          <table className="data">
            <thead><tr><th>Severity</th><th>Problem</th><th>Source</th><th>Seen</th><th /></tr></thead>
            <tbody>
              {issues?.map(i => (
                <tr key={i.id}>
                  <td><span className={`badge ${i.severity === 'WARNING' ? '' : 'red'}`}>{i.severity.toLowerCase()}</span>
                    {i.status === 'ACKNOWLEDGED' && <div className="small muted">acknowledged</div>}</td>
                  <td>{i.message}
                    <details className="small muted"><summary>Details</summary>
                      <div>Code {i.code}{i.surveyName ? ` · survey ${i.surveyName}` : ''} · first seen {ago(i.firstSeen)}</div>
                      <pre style={{ whiteSpace: 'pre-wrap' }}>{JSON.stringify(i.details, null, 2)}</pre>
                    </details></td>
                  <td className="small">{i.sourceName}<div className="muted">{i.entityName}</div></td>
                  <td className="small">{ago(i.lastSeen)}{i.occurrences > 1 && <div className="muted">{i.occurrences} times</div>}
                    {i.resolvedBy && <div className="muted">resolved by {i.resolvedBy}</div>}</td>
                  <td>{!resolved && (
                    <div className="chips">
                      {i.status === 'OPEN' && <button className="chip" onClick={() => run(() => api(`/sync/issues/${i.id}`, { method: 'PUT', body: '{"action":"acknowledge"}' }))}>Acknowledge</button>}
                      <button className="chip" onClick={() => run(() => api(`/sync/issues/${i.id}`, { method: 'PUT', body: '{"action":"resolve"}' }))}>Resolve</button>
                      {i.code === 'RECORDS_MISSING' && (
                        <button className="chip" onClick={() => {
                          if (confirm('Leave these records out of all figures? They stay in the database and come back if the source returns them.')) {
                            run(() => api(`/sync/issues/${i.id}`, { method: 'PUT', body: '{"action":"exclude"}' }), 'Excluded from figures.');
                          }
                        }}>Exclude from figures</button>
                      )}
                    </div>
                  )}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      <div className="card" style={{ marginTop: 14 }}>
        <h2>Recent runs {data?.running && <span className="badge">running…</span>}</h2>
        <table className="data">
          <thead><tr><th>#</th><th>Trigger</th><th>Status</th><th>Started</th><th>Duration</th><th className="num">Surveys</th><th className="num">Fetched</th><th className="num">Issues</th><th>By</th><th>Message</th></tr></thead>
          <tbody>
            {data?.runs.map(r => (
              <tr key={r.id}>
                <td>{r.id}</td><td>{r.trigger.toLowerCase()}</td>
                <td><span className={`badge ${r.status === 'SUCCESS' ? 'green' : r.status === 'RUNNING' ? '' : 'red'}`}>{r.status.toLowerCase()}</span></td>
                <td className="small">{ago(r.startedAt)}</td>
                <td className="small">{r.finishedAt ? `${Math.max(1, Math.round((new Date(r.finishedAt).getTime() - new Date(r.startedAt).getTime()) / 1000))} s` : '—'}</td>
                <td className="num">{fmt(r.surveysSynced)}</td><td className="num">{fmt(r.submissionsFetched)}</td><td className="num">{fmt(r.issues)}</td>
                <td className="small">{r.startedBy}</td><td className="small">{r.message ?? ''}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}
