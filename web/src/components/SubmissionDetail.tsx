'use client';
import { useEffect } from 'react';
import { useApi } from '@/lib/api';
import { dateShort } from '@/lib/format';
import type { Answer, SubmissionDetail as Detail } from '@/lib/types';
import { ConsentBadge } from './ConsentBadge';

/** One submission, as the server allows this user to see it (personal answers arrive already masked). */
export default function SubmissionDetail({ uid, id, onClose }: { uid: string; id: number; onClose: () => void }) {
  const { data, error } = useApi<Detail>(`/surveys/${uid}/submissions/${id}`);
  useEffect(() => {
    const esc = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', esc);
    return () => window.removeEventListener('keydown', esc);
  }, [onClose]);
  return (
    <div className="drawer-back" onClick={onClose}>
      <aside className="drawer" role="dialog" aria-label="Submission" onClick={e => e.stopPropagation()}>
        <div className="cardhead"><h2>Submission {data?.ref}</h2><button className="btn secondary" onClick={onClose}>Close</button></div>
        {error && <div className="error">{error.message}</div>}
        {!data && !error && <div className="empty">Loading…</div>}
        {data && (
          <>
            <p className="small muted">
              {dateShort(data.eventDate)} · {data.unitName ?? data.unit ?? 'area not recorded'} · by {data.submittedBy ?? 'unknown'}
            </p>
            <p className="chips">
              <ConsentBadge consent={data.consent} />
              {data.missingAtSource && <span className="badge red">no longer at source</span>}
              {data.personalVisible ? <span className="badge red">contains personal information; this view is logged</span>
                : <span className="badge grey">personal information hidden</span>}
            </p>
            {data.location && (
              <p className="small">Location {data.location.latitude}, {data.location.longitude}{data.location.generalised && ' (generalised)'}</p>
            )}
            <Answers items={data.answers} />
          </>
        )}
      </aside>
    </div>
  );
}

function Answers({ items }: { items: Answer[] }) {
  return (
    <table className="data">
      <tbody>
        {items.map(a => (
          <tr key={a.name}>
            <td className="small muted" style={{ width: '45%' }}>{a.label}</td>
            <td>{a.repeat
              ? a.repeat.map((row, i) => <div key={i} className="repeat"><Answers items={row} /></div>)
              : a.masked ? <span className="masked">{a.value}</span> : a.value}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
