import { Suspense } from 'react';
import MapView from '@/components/views/MapView';

export default function Page() {
  return <Suspense><MapView /></Suspense>;
}
