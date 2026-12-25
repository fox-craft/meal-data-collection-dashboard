'use client';
import { useState } from 'react';

/** Runs a change and shows whether it worked. */
export function useAction(refresh?: () => void) {
  const [note, setNote] = useState<{ ok: boolean; text: string } | null>(null);
  const run = async (action: () => Promise<unknown>, done = 'Saved.') => {
    setNote(null);
    try {
      await action();
      setNote({ ok: true, text: done });
      return true;
    } catch (e) {
      setNote({ ok: false, text: (e as Error).message });
      return false;
    } finally {
      refresh?.();
    }
  };
  const banner = note && <div className={`notice ${note.ok ? 'card small' : 'error'}`} role="status">{note.text}</div>;
  return { run, banner };
}
