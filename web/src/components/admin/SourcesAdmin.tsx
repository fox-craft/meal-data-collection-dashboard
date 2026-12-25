'use client';
import { useState } from 'react';
import { api, useApi } from '@/lib/api';
import { ago, fmt } from '@/lib/format';
import { useMe } from '@/lib/me';
import { useAction } from './useAction';

type Source = { id: number; entityId: number; entityName: string; type: string; name: string; baseUrl?: string; settings: Record<string, string>;
  hasSecret: boolean; enabled: boolean; lastSuccessAt?: string; surveys: number };
type Entity = { id: number; name: string };

const PLATFORMS: Record<string, { label: string; url: string; secret: string; settings: [string, string][] }> = {
  KOBO: { label: 'KoboToolbox', url: 'https://kf.kobotoolbox.org', secret: 'API token', settings: [['includeIds', 'Only these form ids (optional, comma separated)']] },
  ODK_CENTRAL: { label: 'ODK Central', url: 'https://central.example.org', secret: 'Password (or session token)',
    settings: [['projectId', 'Project id'], ['email', 'Web user email'], ['includeIds', 'Only these form ids (optional)']] },
  SURVEY123: { label: 'ArcGIS Survey123', url: 'https://www.arcgis.com', secret: 'Password (or token / API key)',
    settings: [['username', 'ArcGIS username'], ['owner', 'Form owner (defaults to the username)'], ['surveyIds', 'Only these form item ids (optional)'],
      ['multiSelectFields', 'Multiple-choice field names (comma separated)'], ['serviceHosts', 'Extra feature service hosts (optional)']] },
  MOCK: { label: 'Demo data', url: '', secret: '', settings: [] },
};

type Draft = { id?: number; entityId?: number; type: string; name: string; baseUrl: string; secret: string; settings: Record<string, string> };
const NEW: Draft = { type: 'KOBO', name: '', baseUrl: '', secret: '', settings: {} };

export default function SourcesAdmin() {
  const me = useMe();
  const { data, mutate } = useApi<{ sources: Source[]; types: string[] }>('/admin/sources');
  const { data: entities } = useApi<Entity[]>(me?.permissions.includes('users:manage') ? '/admin/entities' : null);
  const { run, banner } = useAction(() => mutate());
  const [d, setDraft] = useState<Draft>(NEW);
  const [tested, setTested] = useState<Record<number, string>>({});
  const platform = PLATFORMS[d.type];

  const save = async () => {
    const body = { entityId: d.entityId, type: d.type, name: d.name, baseUrl: d.baseUrl, secret: d.secret, settings: d.settings };
    const ok = await run(() => api(d.id ? `/admin/sources/${d.id}` : '/admin/sources', { method: d.id ? 'PUT' : 'POST', body: JSON.stringify(body) }));
    if (ok) setDraft(NEW);
  };
  const test = (s: Source) => run(async () => {
    const r = await api<{ ok: boolean; message: string }>(`/admin/sources/${s.id}/test`, { method: 'POST' });
    setTested(t => ({ ...t, [s.id]: r.message }));
  }, 'Test finished.');

  return (
    <>
      <div className="pagehead"><div><h1>Survey sources</h1><p>Connections to the survey platforms. Any XLSForm based platform with a connector can feed the dashboards.</p></div></div>
      {banner}
      <div className="card" style={{ overflowX: 'auto' }}>
        <table className="data">
          <thead><tr><th>Source</th><th>Platform</th><th>Address</th><th className="num">Surveys</th><th>Last successful sync</th><th>Enabled</th><th /></tr></thead>
          <tbody>
            {data?.sources.map(s => (
              <tr key={s.id}>
                <td><b>{s.name}</b><div className="small muted">{s.entityName}</div></td>
                <td>{PLATFORMS[s.type]?.label ?? s.type}</td>
                <td className="small">{s.baseUrl ?? '—'}{tested[s.id] && <div>{tested[s.id]}</div>}</td>
                <td className="num">{fmt(s.surveys)}</td>
                <td className="small">{ago(s.lastSuccessAt)}</td>
                <td><input type="checkbox" aria-label="Enabled" checked={s.enabled} onChange={e => run(() => api(`/admin/sources/${s.id}`, { method: 'PUT', body: JSON.stringify({ enabled: e.target.checked }) }))} /></td>
                <td><div className="chips">
                  <button className="chip" onClick={() => test(s)}>Test</button>
                  <button className="chip" onClick={() => setDraft({ id: s.id, type: s.type, name: s.name, baseUrl: s.baseUrl ?? '', secret: '', settings: s.settings })}>Edit</button>
                </div></td>
              </tr>
            ))}
          </tbody>
        </table>
        {data && !data.sources.length && <div className="empty">No sources yet.</div>}
      </div>
      <div className="card" style={{ marginTop: 14 }}>
        <h2>{d.id ? `Edit ${d.name}` : 'Add a source'}</h2>
        <div className="form">
          <label>Platform
            <select value={d.type} disabled={!!d.id} onChange={e => setDraft({ ...d, type: e.target.value, settings: {} })}>
              {data?.types.map(t => <option key={t} value={t}>{PLATFORMS[t].label}</option>)}
            </select>
          </label>
          <label>Name<input type="text" value={d.name} onChange={e => setDraft({ ...d, name: e.target.value })} /></label>
          {!d.id && me?.rootEntity && entities && (
            <label>Entity
              <select value={d.entityId ?? me.entityId ?? ''} onChange={e => setDraft({ ...d, entityId: Number(e.target.value) })}>
                {entities.map(e => <option key={e.id} value={e.id}>{e.name}</option>)}
              </select>
            </label>
          )}
          {d.type !== 'MOCK' && (
            <>
              <label>Server address<input type="url" placeholder={platform.url} value={d.baseUrl} onChange={e => setDraft({ ...d, baseUrl: e.target.value })} /></label>
              <label>{platform.secret}<input type="password" autoComplete="new-password" placeholder={d.id ? 'unchanged' : ''} value={d.secret}
                                             onChange={e => setDraft({ ...d, secret: e.target.value })} /></label>
            </>
          )}
          {platform.settings.map(([key, label]) => (
            <label key={key}>{label}<input type="text" value={d.settings[key] ?? ''} onChange={e => setDraft({ ...d, settings: { ...d.settings, [key]: e.target.value } })} /></label>
          ))}
          <div className="filters">
            <button className="btn" disabled={!d.name || (d.type !== 'MOCK' && !d.baseUrl)} onClick={save}>{d.id ? 'Save' : 'Add source'}</button>
            {d.id && <button className="btn secondary" onClick={() => setDraft(NEW)}>Cancel</button>}
          </div>
        </div>
      </div>
    </>
  );
}
