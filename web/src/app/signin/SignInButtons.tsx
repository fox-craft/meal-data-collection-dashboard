'use client';
import { signIn } from 'next-auth/react';
import { useEffect, useState } from 'react';
import { clearActivity } from '@/lib/session';

const DEV_ROLES = ['super.admin', 'icca-admin', 'data-officer', 'icca-manager', 'conservancy-manager', 'security-officer', 'viewer'];

export default function SignInButtons({ dev }: { dev: boolean }) {
  const [role, setRole] = useState('icca-admin');
  const [conservancy, setConservancy] = useState('con05');
  useEffect(clearActivity, []);        // a new sign-in starts a new idle period
  return (
    <>
      <button className="btn" style={{ width: '100%', padding: 11, marginTop: 14 }} onClick={() => signIn('keycloak', { callbackUrl: '/' })}>
        Sign in with your ICCA account
      </button>
      {dev && (
        <div className="dev">
          <b className="small">Development sign-in (no Keycloak)</b>
          <select value={role} onChange={e => setRole(e.target.value)}>
            {DEV_ROLES.map(r => <option key={r}>{r}</option>)}
          </select>
          {role === 'conservancy-manager' && (
            <input type="text" value={conservancy} onChange={e => setConservancy(e.target.value)} placeholder="conservancy code, e.g. con05" />
          )}
          <button className="btn secondary" onClick={() => signIn('dev', {
            username: role.replace('-', '.'), role: role === 'super.admin' ? 'icca-admin' : role, conservancy: role === 'conservancy-manager' ? conservancy : '', callbackUrl: '/',
          })}>Continue as {role}</button>
        </div>
      )}
    </>
  );
}
