'use client';
import { useEffect, useState } from 'react';
import { ACTIVITY_KEY, SIGNED_OUT_KEY, logout } from '@/lib/session';

const WARN_MS = 60_000;

/** Signs out after a period with no activity in any tab of this browser, with a one minute warning. */
export default function IdleGuard({ minutes }: { minutes: number }) {
  const [left, setLeft] = useState<number | null>(null);

  useEffect(() => {
    const limit = minutes * 60_000;
    const last = () => Number(localStorage.getItem(ACTIVITY_KEY)) || Date.now();
    let written = 0;
    const active = () => {
      const now = Date.now();
      if (now - written < 2000) return;
      written = now;
      localStorage.setItem(ACTIVITY_KEY, String(now));
      setLeft(null);
    };
    const check = () => {
      const remaining = limit - (Date.now() - last());
      if (remaining <= 0) logout();
      else setLeft(remaining <= WARN_MS ? Math.ceil(remaining / 1000) : null);
    };
    const otherTab = (e: StorageEvent) => {
      if (e.key === SIGNED_OUT_KEY) window.location.href = '/signin';
    };

    // reopening the app after a long absence must not count as activity first
    if (Date.now() - last() >= limit) { logout(); return; }
    active();
    const events = ['pointerdown', 'pointermove', 'keydown', 'wheel', 'touchstart', 'scroll'] as const;
    events.forEach(e => window.addEventListener(e, active, { passive: true, capture: true }));
    window.addEventListener('storage', otherTab);
    const timer = setInterval(check, 1000);
    return () => {
      events.forEach(e => window.removeEventListener(e, active, { capture: true }));
      window.removeEventListener('storage', otherTab);
      clearInterval(timer);
    };
  }, [minutes]);

  if (left === null) return null;
  return <div className="idle" role="alert">You will be signed out in {left} s. Move the mouse or press a key to stay signed in.</div>;
}
