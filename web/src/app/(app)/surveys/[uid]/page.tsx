import { Suspense } from 'react';
import SurveyView from '@/components/views/SurveyView';

export default async function Page({ params }: { params: Promise<{ uid: string }> }) {
  const { uid } = await params;
  return <Suspense><SurveyView uid={uid} /></Suspense>;
}
