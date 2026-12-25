'use client';
import { useState } from 'react';
import { api, useApi } from '@/lib/api';
import { useAction } from './useAction';

type Field = { name: string; type: string; label?: string; pii: boolean };
type Metric = { label: string; field: string };
type Props = { uid: string; consentField?: string | null; confirmedBy?: string | null; onConsent: (field: string) => void; onConfirmed: () => void };

export default function FieldPrivacy({ uid, consentField, confirmedBy, onConsent, onConfirmed }: Props) {
  const { data, mutate } = useApi<Field[]>(`/admin/surveys/${uid}/fields`);
  const { data: metrics } = useApi<Metric[]>(`/admin/surveys/${uid}/metrics`);
  const [changes, setChanges] = useState<Record<string, boolean>>({});
  const { run, banner } = useAction(() => mutate());
  if (!data) return <div className="empty">Loading…</div>;

  const questions = data.filter(f => !['note', 'begin_repeat', 'start', 'end'].includes(f.type));
  const ticked = (f: Field) => changes[f.name] ?? f.pii;
  const usedBy = (f: Field) => metrics?.filter(m => m.field.split('.').pop() === f.name).map(m => m.label) ?? [];
  const confirm = async () => {
    const personal = data.filter(ticked).map(f => f.name);
    const ok = await run(() => api(`/admin/surveys/${uid}/privacy`, { method: 'PUT', body: JSON.stringify({ personal }) }));
    if (ok) { setChanges({}); onConfirmed(); }
  };

  return (
    <div style={{ background: '#FCF8F5', padding: 12, borderRadius: 8 }}>
      {banner}
      <p className="small">Tick every field that identifies, or could identify, a participant or beneficiary. Ticked fields are hidden from anyone
        without access to personal information and are never shown on dashboards.{' '}
        {confirmedBy ? `Last confirmed by ${confirmedBy}.` : 'The ticks below are suggestions until you confirm them.'}</p>
      <div style={{ maxHeight: 360, overflowY: 'auto' }}>
        <table className="data">
          <thead><tr><th>Personal</th><th>Field</th><th>Question</th><th>Type</th></tr></thead>
          <tbody>
            {questions.map(f => (
              <tr key={f.name}>
                <td><input type="checkbox" aria-label={`${f.name} is personal`} checked={ticked(f)}
                           onChange={e => setChanges({ ...changes, [f.name]: e.target.checked })} /></td>
                <td>{f.name}
                  {usedBy(f).length > 0 && <div className="small muted">data point: {usedBy(f).join(', ')}{ticked(f) && ' (will be left off dashboards)'}</div>}</td>
                <td className="small">{f.label}</td><td className="small muted">{f.type}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="filters" style={{ marginTop: 10 }}>
        <label className="small">Consent question{' '}
          <select value={consentField ?? ''} onChange={e => onConsent(e.target.value)}>
            <option value="">This survey asks no consent</option>
            {questions.map(f => <option key={f.name} value={f.name}>{f.name}</option>)}
          </select>
        </label>
        <button className="btn" onClick={confirm}>Confirm personal information</button>
        <span className="small muted">Once confirmed, unticking a field needs access to personal information.</span>
      </div>
    </div>
  );
}
