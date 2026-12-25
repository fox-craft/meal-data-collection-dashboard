import { getServerSession } from 'next-auth';
import { redirect } from 'next/navigation';
import { authOptions, devAuthEnabled } from '@/lib/auth';
import SignInButtons from './SignInButtons';

export default async function SignIn() {
  if (await getServerSession(authOptions)) redirect('/');
  return (
    <div className="signin">
      <div className="panel">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img src="/icca-logo.png" alt="Isiolo County Conservancies Association" />
        <h1>ICCA Data Hub</h1>
        <p className="muted">Survey data collection platform</p>
        <SignInButtons dev={devAuthEnabled} />
      </div>
    </div>
  );
}
