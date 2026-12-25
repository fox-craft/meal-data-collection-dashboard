'use client';
import { useState } from 'react';
import { api, useApi } from '@/lib/api';

type Metric = { key: string; label: string; field: string; kind: string; unit?: string | null };
type Field = { name: string; type: string; label?: string; pii: boolean };

export default function MetricsEditor({ uid, onDone }: { uid: string; onDone: () => void }) {
  const { data: metrics, mutate } = useApi<Metric[]>(`/admin/surveys/${uid}/metrics`);
  const { data: fields } = useApi<Field[]>(`/admin/surveys/${uid}/fields`);
  const [rows, setRows] = useState<Metric[] | null>(null);
  const [status, setStatus] = useState('');
  const list = rows ?? metrics ?? [];
  // personal fields can never be shown on a dashboard, so they are not offered
  const usable = (fields ?? []).filter(f => !f.pii && ['select_one', 'select_multiple', 'integer', 'decimal', 'calculate'].includes(f.type));
  const update = (i: number, patch: Partial<Metric>) => setRows(list.map((m, j) => (j === i ? { ...m, ...patch } : m)));
  const save = async () => {
    setStatus('Saving and regenerating statistics…');
    try {
      await api(`/admin/surveys/${uid}/metrics`, { method: 'PUT', body: JSON.stringify(list) });
      setRows(null); mutate(); onDone();
    } catch (e) { setStatus((e as Error).message); }
  };
  return (
    <div style={{ background: '#FCF8F5', padding: 12, borderRadius: 8 }}>
      <table className="data">
        <thead><tr><th>Label</th><th>Field</th><th>Summary</th><th>Unit</th><th /></tr></thead>
        <tbody>
          {list.map((m, i) => (
            <tr key={i}>
              <td><input type="text" value={m.label} onChange={e => update(i, { label: e.target.value })} /></td>
              <td>
                <select value={m.field} onChange={e => update(i, { field: e.target.value, key: e.target.value.replace(/\W/g, '_').toLowerCase() + (m.kind === 'CATEGORY' ? '' : `_${m.kind.toLowerCase()}`) })}>
                  {!usable.some(f => f.name === m.field) && <option value={m.field}>{m.field}</option>}
                  {usable.map(f => <option key={f.name} value={f.name}>{f.name} ({f.type})</option>)}
                </select>
              </td>
              <td>
                <select value={m.kind} onChange={e => update(i, { kind: e.target.value })}>
                  <option value="CATEGORY">Count by answer</option><option value="SUM">Sum</option><option value="AVG">Average</option>
                  <option value="AVG_POSITIVE">Average (ignore 0)</option><option value="PCT_YES">% answering yes</option>
                </select>
              </td>
              <td><input type="text" value={m.unit ?? ''} style={{ width: 80 }} onChange={e => update(i, { unit: e.target.value || null })} /></td>
              <td><button className="chip" onClick={() => setRows(list.filter((_, j) => j !== i))}>Remove</button></td>
            </tr>
          ))}
        </tbody>
      </table>
      <div className="filters" style={{ marginTop: 8 }}>
        <button className="chip" onClick={() => setRows([...list, { key: `metric_${list.length + 1}`, label: 'New data point', field: usable[0]?.name ?? '', kind: 'CATEGORY', unit: null }])}>+ Add data point</button>
        <button className="btn" onClick={rows ? save : onDone}>{rows ? 'Save and continue' : 'Continue'}</button>
        <span className="small muted">{status}</span>
      </div>
    </div>
  );
}
