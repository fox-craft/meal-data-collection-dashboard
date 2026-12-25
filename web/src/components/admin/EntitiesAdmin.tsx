'use client';
import { useState } from 'react';
import { api, useApi } from '@/lib/api';
import { fmt } from '@/lib/format';
import { useCan } from '@/lib/me';
import { useAction } from './useAction';

type Entity = { id: number; code: string; name: string; root: boolean; active: boolean; unitLabel: string; unitField: string;
  piiHidden: boolean; users: number; surveys: number };

const EMPTY = { code: '', name: '', unitLabel: '', unitField: '', username: '', fullName: '', email: '', temporaryPassword: '' };

export default function EntitiesAdmin() {
  const { data, mutate } = useApi<Entity[]>('/admin/entities');
  const can = useCan();
  const { run, banner } = useAction(() => mutate());
  const [d, setDraft] = useState(EMPTY);
  const update = (e: Entity, body: Partial<Entity>) => run(() => api(`/admin/entities/${e.id}`, { method: 'PUT', body: JSON.stringify(body) }), `Saved ${e.name}.`);
  const field = (key: keyof typeof EMPTY, label: string, type = 'text') => (
    <label>{label}<input type={type} value={d[key]} autoComplete="off" onChange={e => setDraft({ ...d, [key]: e.target.value })} /></label>
  );
  const create = async () => {
    const ok = await run(() => api('/admin/entities', { method: 'POST', body: JSON.stringify({
      code: d.code.toUpperCase(), name: d.name, unitLabel: d.unitLabel, unitField: d.unitField,
      admin: { username: d.username, fullName: d.fullName, email: d.email, temporaryPassword: d.temporaryPassword } }) }), `Created ${d.name}.`);
    if (ok) setDraft(EMPTY);
  };
  return (
    <>
      <div className="pagehead"><div><h1>Entities</h1><p>Each entity has its own users, roles, survey sources and data. The parent entity sees all of them.</p></div></div>
      {banner}
      <div className="card" style={{ overflowX: 'auto' }}>
        <table className="data">
          <thead><tr><th>Entity</th><th>Sub-division name</th><th>Sub-division form field</th><th className="num">Users</th><th className="num">Surveys</th><th>Hide all personal information</th><th>Active</th></tr></thead>
          <tbody>
            {data?.map(e => (
              <tr key={e.id}>
                <td><b>{e.name}</b> {e.root && <span className="badge">parent</span>}<div className="small muted">{e.code}</div></td>
                <td><input type="text" aria-label="Sub-division name" defaultValue={e.unitLabel} onBlur={x => x.target.value !== e.unitLabel && update(e, { unitLabel: x.target.value })} /></td>
                <td><input type="text" aria-label="Sub-division form field" defaultValue={e.unitField} onBlur={x => x.target.value !== e.unitField && update(e, { unitField: x.target.value })} /></td>
                <td className="num">{fmt(e.users)}</td><td className="num">{fmt(e.surveys)}</td>
                <td><input type="checkbox" aria-label="Hide personal information" checked={e.piiHidden} onChange={x => update(e, { piiHidden: x.target.checked })} />
                  {e.root && <span className="small muted"> whole platform</span>}</td>
                <td><input type="checkbox" aria-label="Active" disabled={e.root || !can('entities:manage')} checked={e.active} onChange={x => update(e, { active: x.target.checked })} /></td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {can('entities:manage') && (
        <div className="card" style={{ marginTop: 14 }}>
          <h2>New entity and its administrator</h2>
          <div className="form">
            {field('code', 'Entity code (e.g. NAKU)')}{field('name', 'Entity name')}{field('unitLabel', 'Sub-division name (e.g. Ward)')}
            {field('unitField', 'Sub-division form field (e.g. ward)')}{field('username', 'Administrator username')}{field('fullName', 'Administrator name')}
            {field('email', 'Administrator email', 'email')}{field('temporaryPassword', 'Temporary password', 'password')}
            <div><button className="btn" disabled={!d.code || !d.name || !d.username} onClick={create}>Create entity</button></div>
          </div>
        </div>
      )}
    </>
  );
}
