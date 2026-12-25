'use client';
import { Fragment, useState } from 'react';
import { api, useApi } from '@/lib/api';
import { ago, fmt } from '@/lib/format';
import { useCan } from '@/lib/me';
import { useAction } from './useAction';
import MetricsEditor from './MetricsEditor';
import FieldPrivacy from './FieldPrivacy';
import AccessRules from './AccessRules';

type Row = { uid: string; name: string; formId?: string; enabled: boolean; restricted: boolean; aggregateOnly: boolean; consentField?: string | null;
  privacyConfirmedAt?: string | null; privacyConfirmedBy?: string | null;
  target?: number | null; sourceCount?: number | null; stored: number; missing: number; lastSyncedAt?: string | null; entityName: string; sourceName?: string };

export default function SurveysAdmin() {
  const { data, mutate } = useApi<Row[]>('/admin/surveys');
  const can = useCan();
  const setup = can('surveys:manage');
  const [open, setOpen] = useState<{ uid: string; tab: string } | null>(null);
  const { run, banner } = useAction(() => mutate());
  const save = (uid: string, body: Partial<Row>) => run(() => api(`/admin/surveys/${uid}`, { method: 'PUT', body: JSON.stringify(body) }));
  const tabs = [...(setup ? [['metrics', '1. Data points'], ['fields', '2. Personal information']] : []), ...(can('users:manage') ? [['access', 'Access']] : [])];

  return (
    <>
      <div className="pagehead"><div><h1>Survey setup</h1><p>Set up each survey: choose its dashboard data points, then confirm which fields are personal information.</p></div></div>
      {banner}
      <div className="card" style={{ overflowX: 'auto' }}>
        <table className="data">
          <thead><tr><th>Survey</th><th>Shown</th><th>Restricted</th><th>Totals only</th><th className="num">At source</th><th className="num">Stored</th><th>Target</th><th>Synced</th><th /></tr></thead>
          <tbody>
            {data?.map(s => (
              <Fragment key={s.uid}>
                <tr>
                  <td>{s.name}<div className="small muted">{s.entityName} · {s.sourceName ?? 'no source'} · {s.formId}</div>
                    {!s.privacyConfirmedAt && (setup
                      ? <button className="chip on" onClick={() => setOpen({ uid: s.uid, tab: 'metrics' })}>Set up: personal fields not confirmed</button>
                      : <span className="badge red">personal fields not confirmed</span>)}</td>
                  <td><input type="checkbox" aria-label="Shown" disabled={!setup} checked={s.enabled} onChange={e => save(s.uid, { enabled: e.target.checked })} /></td>
                  <td><input type="checkbox" aria-label="Restricted" disabled={!setup} checked={s.restricted} onChange={e => save(s.uid, { restricted: e.target.checked })} /></td>
                  <td><input type="checkbox" aria-label="Totals only" disabled={!setup} checked={s.aggregateOnly} onChange={e => save(s.uid, { aggregateOnly: e.target.checked })} /></td>
                  <td className="num">{fmt(s.sourceCount)}</td>
                  <td className="num">{fmt(s.stored)}{s.missing > 0 && <div className="small" style={{ color: 'var(--danger)' }}>{fmt(s.missing)} not at source</div>}</td>
                  <td><input type="number" min={0} disabled={!setup} defaultValue={s.target ?? ''} style={{ width: 90 }} placeholder="none"
                             onBlur={e => { const t = Number(e.target.value) || 0; if (t !== (s.target ?? 0)) save(s.uid, { target: t }); }} /></td>
                  <td className="small">{ago(s.lastSyncedAt)}</td>
                  <td><div className="chips">
                    {tabs.map(([tab, label]) => {
                      const on = open?.uid === s.uid && open.tab === tab;
                      return <button key={tab} className={`chip ${on ? 'on' : ''}`} onClick={() => setOpen(on ? null : { uid: s.uid, tab })}>{label}</button>;
                    })}
                  </div></td>
                </tr>
                {open?.uid === s.uid && (
                  <tr><td colSpan={9}>
                    {open.tab === 'metrics' && <MetricsEditor uid={s.uid} onDone={() => setOpen({ uid: s.uid, tab: 'fields' })} />}
                    {open.tab === 'fields' && <FieldPrivacy uid={s.uid} consentField={s.consentField} confirmedBy={s.privacyConfirmedAt ? s.privacyConfirmedBy : null}
                                                           onConsent={f => save(s.uid, { consentField: f })} onConfirmed={() => { setOpen(null); mutate(); }} />}
                    {open.tab === 'access' && <AccessRules uid={s.uid} />}
                  </td></tr>
                )}
              </Fragment>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}
