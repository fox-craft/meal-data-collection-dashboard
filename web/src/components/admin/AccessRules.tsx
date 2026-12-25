'use client';
import { useState } from 'react';
import { api, useApi } from '@/lib/api';
import { useAction } from './useAction';

type Rule = { userId?: number | null; roleCode?: string | null; access?: string | null; pii?: string | null; aggregateOnly: boolean };
type Users = { users: { id: number; username: string; entityName?: string }[] };
type Role = { code: string; name: string };

export default function AccessRules({ uid }: { uid: string }) {
  const { data: stored, mutate } = useApi<Rule[]>(`/admin/surveys/${uid}/rules`);
  const { data: users } = useApi<Users>('/admin/users');
  const { data: roles } = useApi<Role[]>('/admin/roles');
  const [draft, setDraft] = useState<Rule[] | null>(null);
  const { run, banner } = useAction(() => mutate());
  const rules = draft ?? stored ?? [];
  const update = (i: number, patch: Partial<Rule>) => setDraft(rules.map((r, j) => (j === i ? { ...r, ...patch } : r)));
  const subject = (r: Rule) => (r.userId != null ? `u:${r.userId}` : r.roleCode ? `r:${r.roleCode}` : '');
  const save = async () => {
    const ok = await run(() => api(`/admin/surveys/${uid}/rules`, { method: 'PUT', body: JSON.stringify(rules.filter(subject)) }));
    if (ok) setDraft(null);
  };
  const choice = (value: string | null | undefined, label: string, onChange: (v: string | null) => void) => (
    <select aria-label={label} value={value ?? ''} onChange={e => onChange(e.target.value || null)}>
      <option value="">As usual</option><option value="GRANT">Grant</option><option value="DENY">Deny</option>
    </select>
  );
  return (
    <div style={{ background: '#FCF8F5', padding: 12, borderRadius: 8 }}>
      {banner}
      <p className="small muted">Exceptions for this survey. A rule for a user beats rules for their roles. You cannot change rules that apply to yourself.</p>
      <table className="data">
        <thead><tr><th>User or role</th><th>Survey</th><th>Personal information</th><th>Totals only</th><th /></tr></thead>
        <tbody>
          {rules.map((r, i) => (
            <tr key={i}>
              <td>
                <select aria-label="User or role" value={subject(r)} onChange={e => {
                  const [kind, id] = e.target.value.split(':');
                  update(i, { userId: kind === 'u' ? Number(id) : null, roleCode: kind === 'r' ? id : null });
                }}>
                  <option value="">Choose…</option>
                  <optgroup label="Roles">{roles?.map(x => <option key={x.code} value={`r:${x.code}`}>{x.name}</option>)}</optgroup>
                  <optgroup label="Users">{users?.users.map(x => <option key={x.id} value={`u:${x.id}`}>{x.username} ({x.entityName ?? 'no entity'})</option>)}</optgroup>
                </select>
              </td>
              <td>{choice(r.access, 'Survey access', v => update(i, { access: v }))}</td>
              <td>{choice(r.pii, 'Personal information', v => update(i, { pii: v }))}</td>
              <td><input type="checkbox" aria-label="Totals only" checked={r.aggregateOnly} onChange={e => update(i, { aggregateOnly: e.target.checked })} /></td>
              <td><button className="chip" onClick={() => setDraft(rules.filter((_, j) => j !== i))}>Remove</button></td>
            </tr>
          ))}
        </tbody>
      </table>
      <div className="filters" style={{ marginTop: 8 }}>
        <button className="chip" onClick={() => setDraft([...rules, { aggregateOnly: false }])}>+ Add rule</button>
        <button className="btn" onClick={save} disabled={!draft}>Save</button>
      </div>
    </div>
  );
}
