'use client';
import useSWR, { SWRConfiguration } from 'swr';
import { getSession } from 'next-auth/react';
import { logout } from './session';

export class ApiError extends Error {
  constructor(public status: number, message: string) { super(message); }
}

export async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const call = () => fetch(`/api/backend${path}`, { ...init, headers: { 'Content-Type': 'application/json', ...(init?.headers ?? {}) } });
  let res = await call();
  if (res.status === 401) {
    // the token may have expired while the computer slept: refresh it and try once more before giving up
    await getSession();
    res = await call();
    if (res.status === 401) await logout();
  }
  if (!res.ok) {
    let msg = res.statusText;
    try { const b = await res.json(); msg = b.message ?? b.detail ?? msg; } catch { /* empty body */ }
    throw new ApiError(res.status, msg);
  }
  const text = res.status === 204 ? '' : await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export function useApi<T>(path: string | null, config?: SWRConfiguration) {
  return useSWR<T>(path, (p: string) => api<T>(p), { revalidateOnFocus: false, ...config });
}

/** Builds ?from=..&to=..&unit=.. from a filter, skipping empty values. */
export function query(params: Record<string, string | number | boolean | undefined | null | string[]>) {
  const q = new URLSearchParams();
  Object.entries(params).forEach(([k, v]) => {
    if (v === undefined || v === null || v === '' || v === false || (Array.isArray(v) && v.length === 0)) return;
    q.set(k, Array.isArray(v) ? v.join(',') : String(v));
  });
  const s = q.toString();
  return s ? `?${s}` : '';
}
