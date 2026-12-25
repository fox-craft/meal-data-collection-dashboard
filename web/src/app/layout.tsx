import type { Metadata } from 'next';
import './globals.css';
import 'maplibre-gl/dist/maplibre-gl.css';
import Providers from '@/components/Providers';

export const metadata: Metadata = {
  title: 'ICCA Data Collection Platform',
  description: 'Progress of data collection: surveys, responses and locations',
  icons: { icon: '/icca-logo.png' },
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en">
      <body><Providers>{children}</Providers></body>
    </html>
  );
}
