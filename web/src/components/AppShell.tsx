'use client';
import Link from 'next/link';
import Image from 'next/image';
import { usePathname } from 'next/navigation';
import { signIn, useSession } from 'next-auth/react';
import { useEffect } from 'react';
import { useApi } from '@/lib/api';
import { MeContext } from '@/lib/me';
import { logout } from '@/lib/session';
import type { Me, SyncIssue } from '@/lib/types';
import IdleGuard from './IdleGuard';

type Item = { href: string; label: string; perm: string[]; icon: string };
const NAV: Item[] = [
  { href: '/', label: 'Overview', perm: ['overview:read'], icon: '▦' },
  { href: '/surveys', label: 'Surveys', perm: ['survey:read'], icon: '☰' },
  { href: '/map', label: 'Map', perm: ['map:read'], icon: '◉' },
];
const ADMIN: Item[] = [
  { href: '/admin/sync', label: 'Sync & issues', perm: ['sync:run'], icon: '⟳' },
  { href: '/admin/surveys', label: 'Survey setup', perm: ['surveys:manage', 'users:manage'], icon: '⚙' },
  { href: '/admin/sources', label: 'Survey sources', perm: ['sources:manage'], icon: '⇄' },
  { href: '/admin/entities', label: 'Entities', perm: ['users:manage'], icon: '⌂' },
  { href: '/admin/users', label: 'Users', perm: ['users:manage'], icon: '👤' },
  { href: '/admin/roles', label: 'Roles & permissions', perm: ['users:manage'], icon: '🔑' },
  { href: '/admin/audit', label: 'Audit log', perm: ['audit:read'], icon: '🗒' },
];

export default function AppShell({ children, idleMinutes }: { children: React.ReactNode; idleMinutes: number }) {
  const path = usePathname();
  const { data: session } = useSession();
  const { data: me, error } = useApi<Me>('/me');
  const can = (p: string) => Boolean(me?.permissions.includes(p));
  const { data: issues } = useApi<SyncIssue[]>(can('sync:run') ? '/sync/issues' : null, { refreshInterval: 60_000 });
  const s = session as { error?: string; provider?: string } | null;
  useEffect(() => {
    if (s?.error === 'RefreshAccessTokenError') logout();
  }, [s?.error]);

  const open = issues?.filter(i => i.status === 'OPEN').length ?? 0;
  const isActive = (href: string) => (href === '/' ? path === '/' : path.startsWith(href));
  const link = (n: Item) => n.perm.some(can) && (
    <Link key={n.href} href={n.href} className={`navlink ${isActive(n.href) ? 'active' : ''}`}>
      <span aria-hidden>{n.icon}</span>{n.label}
      {n.href === '/admin/sync' && open > 0 && <span className="count" title="Open sync issues">{open}</span>}
    </Link>
  );

  return (
    <MeContext.Provider value={me ?? null}>
      <IdleGuard minutes={idleMinutes} />
      <div className="shell">
        <aside className="sidebar">
          <div className="brand">
            <Image src="/icca-logo.png" alt="ICCA" width={46} height={24} />
            <div><b>ICCA Data Hub</b><span>{me?.entityName ?? 'Data collection platform'}</span></div>
          </div>
          {NAV.map(link)}
          {ADMIN.some(a => a.perm.some(can)) && <div className="section">Administration</div>}
          {ADMIN.map(link)}
          <div className="user">
            <b>{me?.name ?? session?.user?.name ?? '…'}</b>
            <div>{me?.superAdmin ? 'super administrator' : me?.roles.join(', ').replaceAll('_', ' ').toLowerCase()}</div>
            {me?.unit && <div>{me.unitLabel}: {me.unitName}</div>}
            <div className="chips" style={{ marginTop: 10 }}>
              <button className="btn secondary small" onClick={logout}>Sign out</button>
              {s?.provider === 'keycloak' && (
                <button className="btn secondary small" onClick={() => signIn('keycloak', { callbackUrl: path }, { kc_action: 'UPDATE_PASSWORD' })}>
                  Change password
                </button>
              )}
            </div>
          </div>
        </aside>
        <main className="main">
          {error ? <div className="error">Could not load your profile: {error.message}</div>
            : !me ? <div className="empty">Loading…</div>
            : me.permissions.length === 0 ? <div className="card empty">Your account has no access yet. Ask an administrator to add you to your organisation.</div>
            : children}
        </main>
      </div>
    </MeContext.Provider>
  );
}
