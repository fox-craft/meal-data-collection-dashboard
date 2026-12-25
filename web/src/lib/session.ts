'use client';
import { signOut } from 'next-auth/react';

/** Shared by all tabs: when the user last did something, and when a tab signed out. */
export const ACTIVITY_KEY = 'lastActivity';
export const SIGNED_OUT_KEY = 'signedOutAt';

export function clearActivity() {
  try { localStorage.removeItem(ACTIVITY_KEY); } catch { /* storage disabled */ }
}

let leaving = false;

/** Ends the platform and Keycloak sessions, and tells the other tabs. */
export async function logout() {
  if (leaving) return;
  leaving = true;
  clearActivity();
  try {
    const r = await fetch('/api/auth/federated-logout');
    const { url } = await r.json();
    await signOut({ redirect: false });
    localStorage.setItem(SIGNED_OUT_KEY, String(Date.now()));
    window.location.href = url;
  } catch {
    await signOut({ callbackUrl: '/signin' });
  }
}
