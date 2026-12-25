'use client';
import { SessionProvider } from 'next-auth/react';

export default function Providers({ children }: { children: React.ReactNode }) {
  // polling the session refreshes the access token in the background while the app is open
  return <SessionProvider refetchInterval={60} refetchOnWindowFocus refetchWhenOffline={false}>{children}</SessionProvider>;
}
