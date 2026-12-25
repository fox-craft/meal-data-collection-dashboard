'use client';
import { useState } from 'react';
import { api, useApi } from '@/lib/api';
import type { Unit } from '@/lib/types';
import { ago } from '@/lib/format';
import { useMe } from '@/lib/me';
import { useAction } from './useAction';

type User = { id: number; username: string; email?: string; fullName?: string; unit?: string | null; active: boolean; superAdmin: boolean;
  piiAccess?: string | null; aggregateOnly: boolean; entityId?: number | null; entityName?: string; pending: boolean; lastLoginAt?: string; roles: string[] };
type Role = { code: string; name: string; entityId?: number | null };
type Entity = { id: number; name: string };

const EMPTY = { username: '', fullName: '', email: '', temporaryPassword: '', entityId: '', role: 'VIEWER' };

export default function UsersAdmin() {
  const me = useMe();
  const { data, mutate } = useApi<{ users: User[]; canCreateLogins: boolean }>('/admin/users');
  const { data: roles } = useApi<Role[]>('/admin/roles');
  const { data: entities } = useApi<Entity[]>('/admin/entities');
  const { data: units } = useApi<Unit[]>('/units');
  const { run, banner } = useAction(() => mutate());
  const [draft, setDraft] = useState(EMPTY);
  const label = me?.unitLabel ?? 'Area';

  const save = (u: User, patch: Record<string, unknown>) =>
    run(() => api(`/admin/users/${u.id}`, { method: 'PUT', body: JSON.stringify(patch) }), `Saved ${u.username}.`);
  const rolesFor = (entity?: number | null) => roles?.filter(r => r.entityId == null || r.entityId === entity) ?? [];
  const entity = Number(draft.entityId) || me?.entityId;
  const canAdd = data && (data.canCreateLogins || me?.rootEntity);

  const create = async () => {
    const ok = await run(() => api('/admin/users', {
      method: 'POST',
      body: JSON.stringify({ username: draft.username, fullName: draft.fullName, email: draft.email,
        temporaryPassword: draft.temporaryPassword, entityId: entity, roles: [draft.role] }),
    }), `Added ${draft.username}.`);
    if (ok) setDraft(EMPTY);
  };

  return (
    <>
      <div className="pagehead">
        <div><h1>Users</h1><p>Each user belongs to one entity. Roles from Keycloak apply automatically; roles ticked here are added on top.</p></div>
      </div>
      {banner}
      {canAdd && (
        <div className="card" style={{ marginBottom: 14 }}>
          <h2>Add a user</h2>
          <div className="form">
            <label>Username<input type="text" value={draft.username} autoComplete="off" onChange={e => setDraft({ ...draft, username: e.target.value })} /></label>
            <label>Full name<input type="text" value={draft.fullName} onChange={e => setDraft({ ...draft, fullName: e.target.value })} /></label>
            <label>Email<input type="email" value={draft.email} onChange={e => setDraft({ ...draft, email: e.target.value })} /></label>
            {data.canCreateLogins && (
              <label>Temporary password<input type="password" value={draft.temporaryPassword} autoComplete="new-password"
                                              onChange={e => setDraft({ ...draft, temporaryPassword: e.target.value })} /></label>
            )}
            {me?.rootEntity && (
              <label>Entity
                <select value={draft.entityId || String(me.entityId)} onChange={e => setDraft({ ...draft, entityId: e.target.value })}>
                  {entities?.map(e => <option key={e.id} value={e.id}>{e.name}</option>)}
                </select>
              </label>
            )}
            <label>Role
              <select value={draft.role} onChange={e => setDraft({ ...draft, role: e.target.value })}>
                {rolesFor(entity).map(r => <option key={r.code} value={r.code}>{r.name}</option>)}
              </select>
            </label>
            <div><button className="btn" disabled={!draft.username || (data.canCreateLogins && !draft.temporaryPassword)} onClick={create}>Add user</button></div>
          </div>
          {!data.canCreateLogins && <p className="small muted">This adds the platform account. Create the login with the same username in Keycloak.</p>}
        </div>
      )}
      <div className="card" style={{ overflowX: 'auto' }}>
        <table className="data">
          <thead><tr><th>User</th><th>Entity</th><th>Roles</th><th>{label}</th><th>Personal information</th><th>Totals only</th><th>Active</th><th>Last sign-in</th></tr></thead>
          <tbody>
            {data?.users.map(u => {
              const self = u.username === me?.username;
              // the super administrator is only editable by themselves; nobody else changes their own access
              const locked = (u.superAdmin && !self) || (self && !me?.superAdmin);
              return (
                <tr key={u.id}>
                  <td><b>{u.fullName ?? u.username}</b> {u.superAdmin && <span className="badge red">super admin</span>}
                    {u.pending && <span className="badge grey">not signed in yet</span>}
                    <div className="small muted">{u.username}{u.email ? ` · ${u.email}` : ''}</div></td>
                  <td>
                    {me?.rootEntity && !locked && !u.superAdmin ? (
                      <select aria-label="Entity" value={u.entityId ?? ''} onChange={e => save(u, { entityId: Number(e.target.value), roles: [] })}>
                        {u.entityId == null && <option value="">No entity</option>}
                        {entities?.map(e => <option key={e.id} value={e.id}>{e.name}</option>)}
                      </select>
                    ) : <span className="small">{u.entityName ?? 'No entity'}</span>}
                  </td>
                  <td>
                    <div className="chips">
                      {rolesFor(u.entityId).map(r => (
                        <button key={r.code} disabled={locked} className={`chip ${u.roles.includes(r.code) ? 'on' : ''}`}
                                onClick={() => save(u, { roles: u.roles.includes(r.code) ? u.roles.filter(x => x !== r.code) : [...u.roles, r.code] })}>
                          {r.name}
                        </button>
                      ))}
                    </div>
                  </td>
                  <td>
                    <select aria-label={label} disabled={locked} value={u.unit ?? ''} onChange={e => save(u, { unit: e.target.value })}>
                      <option value="">Not limited</option>
                      {u.unit && !units?.some(c => c.code === u.unit) && <option value={u.unit}>{u.unit}</option>}
                      {units?.map(c => <option key={c.code} value={c.code}>{c.name}</option>)}
                    </select>
                  </td>
                  <td>
                    <select aria-label="Personal information" disabled={locked} value={u.piiAccess ?? ''} onChange={e => save(u, { piiAccess: e.target.value })}>
                      <option value="">By role</option><option value="GRANT">Granted</option><option value="DENY">Denied</option>
                    </select>
                  </td>
                  <td><input type="checkbox" aria-label="Totals only" disabled={locked || u.superAdmin} checked={u.aggregateOnly} onChange={e => save(u, { aggregateOnly: e.target.checked })} /></td>
                  <td><input type="checkbox" aria-label="Active" disabled={self || u.superAdmin} checked={u.active} onChange={e => save(u, { active: e.target.checked })} /></td>
                  <td className="small">{ago(u.lastLoginAt)}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </>
  );
}
