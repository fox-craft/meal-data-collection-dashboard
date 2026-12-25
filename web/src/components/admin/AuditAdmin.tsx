'use client';
import { useApi } from '@/lib/api';

type Row = { id: number; at: string; actor: string; action: string; target?: string; details: string; entityName?: string };

export default function AuditAdmin() {
  const { data, error } = useApi<Row[]>('/admin/audit');
  return (
    <>
      <div className="pagehead"><div><h1>Audit log</h1><p>Who viewed personal information and who changed access.</p></div></div>
      {error && <div className="error">{error.message}</div>}
      <div className="card" style={{ overflowX: 'auto' }}>
        <table className="data">
          <thead><tr><th>When</th><th>Who</th><th>What</th><th>On</th><th>Entity</th><th>Details</th></tr></thead>
          <tbody>
            {data?.map(r => (
              <tr key={r.id}>
                <td className="small">{new Date(r.at).toLocaleString('en-KE')}</td><td>{r.actor}</td>
                <td>{r.action.replaceAll('_', ' ').toLowerCase()}</td><td className="small">{r.target}</td>
                <td className="small">{r.entityName}</td><td className="small muted">{r.details === '{}' ? '' : r.details}</td>
              </tr>
            ))}
          </tbody>
        </table>
        {data && !data.length && <div className="empty">Nothing recorded yet.</div>}
      </div>
    </>
  );
}
