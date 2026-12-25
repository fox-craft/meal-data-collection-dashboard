import { Suspense } from 'react';
import SurveysView from '@/components/views/SurveysView';

export default function Page() {
  return <Suspense><SurveysView /></Suspense>;
}
