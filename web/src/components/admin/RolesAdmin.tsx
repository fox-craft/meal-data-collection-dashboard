'use client';
import { useState } from 'react';
import { api, useApi } from '@/lib/api';
import { useMe } from '@/lib/me';
import { useAction } from './useAction';

type Role = { code: string; name: string; description?: string; keycloakRole?: string | null; systemRole: boolean; editable: boolean;
  entityId?: number | null; entityName?: string | null; requiresUnit: boolean; permissions: string[] };
type Permission = { code: string; description: string };
type Entity = { id: number; name: string };

const EMPTY = { code: '', name: '', keycloakRole: '', entityId: '' };

export default function RolesAdmin() {
  const me = useMe();
  const { data: roles, mutate } = useApi<Role[]>('/admin/roles');
  const { data: perms } = useApi<Permission[]>('/admin/permissions');
  const { data: entities } = useApi<Entity[]>('/admin/entities');
  const { run, banner } = useAction(() => mutate());
  const [draft, setDraft] = useState(EMPTY);
  const label = (me?.unitLabel ?? 'area').toLowerCase();

  const update = (r: Role, patch: Partial<Role>) =>
    run(() => api(`/admin/roles/${r.code}`, { method: 'PUT', body: JSON.stringify({ ...r, ...patch }) }), `Updated ${r.name}.`);
  const toggle = (r: Role, p: string) => update(r, { permissions: r.permissions.includes(p) ? r.permissions.filter(x => x !== p) : [...r.permissions, p] });
  const create = async () => {
    const ok = await run(() => api('/admin/roles', { method: 'POST', body: JSON.stringify({
      code: draft.code.toUpperCase(), name: draft.name, keycloakRole: draft.keycloakRole, entityId: Number(draft.entityId) || null,
      permissions: ['overview:read'] }) }), 'Role created.');
    if (ok) setDraft(EMPTY);
  };

  return (
    <>
      <div className="pagehead">
        <div><h1>Roles and permissions</h1><p>Shared roles apply to every entity and are managed by the parent entity. Each entity can add its own.
          &ldquo;aggregate-only&rdquo; overrides any other permission to see individual submissions.</p></div>
      </div>
      {banner}
      <div className="card" style={{ overflowX: 'auto' }}>
        <table className="data">
          <thead>
            <tr><th>Permission</th>{roles?.map(r => (
              <th key={r.code} style={{ textAlign: 'center' }}>{r.name}
                <div className="small muted">{r.entityName ?? 'shared'}{r.keycloakRole ? ` · ${r.keycloakRole}` : ''}</div></th>
            ))}</tr>
          </thead>
          <tbody>
            {perms?.map(p => (
              <tr key={p.code}>
                <td><b>{p.code}</b><div className="small muted">{p.description}</div></td>
                {roles?.map(r => (
                  <td key={r.code} style={{ textAlign: 'center' }}>
                    <input type="checkbox" disabled={!r.editable || (p.code === 'entities:manage' && !me?.rootEntity)}
                           checked={r.permissions.includes(p.code)} onChange={() => toggle(r, p.code)} aria-label={`${r.name}: ${p.code}`} />
                  </td>
                ))}
              </tr>
            ))}
            <tr><td><b>Limited to one {label}</b><div className="small muted">Holders with no {label} set see no data</div></td>
              {roles?.map(r => <td key={r.code} style={{ textAlign: 'center' }}>
                <input type="checkbox" aria-label={`${r.name}: needs a ${label}`} disabled={!r.editable} checked={r.requiresUnit} onChange={e => update(r, { requiresUnit: e.target.checked })} />
              </td>)}
            </tr>
            <tr><td />{roles?.map(r => <td key={r.code} style={{ textAlign: 'center' }}>{!r.systemRole && r.editable && (
              <button className="chip" onClick={() => run(() => api(`/admin/roles/${r.code}`, { method: 'DELETE' }), 'Role deleted.')}>Delete</button>
            )}</td>)}</tr>
          </tbody>
        </table>
      </div>
      <div className="card" style={{ marginTop: 14 }}>
        <h2>New role</h2>
        <div className="filters">
          <input type="text" placeholder="CODE (e.g. DONOR)" value={draft.code} onChange={e => setDraft({ ...draft, code: e.target.value })} />
          <input type="text" placeholder="Name" value={draft.name} onChange={e => setDraft({ ...draft, name: e.target.value })} />
          {me?.rootEntity && (
            <>
              <select aria-label="Entity" value={draft.entityId} onChange={e => setDraft({ ...draft, entityId: e.target.value })}>
                <option value="">Shared by all entities</option>
                {entities?.map(e => <option key={e.id} value={e.id}>{e.name}</option>)}
              </select>
              <input type="text" placeholder="Keycloak realm role (optional)" value={draft.keycloakRole} onChange={e => setDraft({ ...draft, keycloakRole: e.target.value })} />
            </>
          )}
          <button className="btn" disabled={!draft.code || !draft.name} onClick={create}>Create</button>
        </div>
      </div>
    </>
  );
}
