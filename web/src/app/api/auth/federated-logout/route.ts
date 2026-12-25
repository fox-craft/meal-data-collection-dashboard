import { getToken } from 'next-auth/jwt';
import { NextRequest, NextResponse } from 'next/server';
import { keycloakIssuer } from '@/lib/auth';

/** Ends the Keycloak session too, so signing out of the dashboard signs the user out of SSO. */
export async function GET(req: NextRequest) {
  const token = (await getToken({ req, secret: process.env.NEXTAUTH_SECRET })) as { idToken?: string } | null;
  const base = process.env.NEXTAUTH_URL ?? req.nextUrl.origin;
  if (!token?.idToken) return NextResponse.json({ url: `${base}/signin` });
  const url = new URL(`${keycloakIssuer}/protocol/openid-connect/logout`);
  url.searchParams.set('id_token_hint', token.idToken);
  url.searchParams.set('post_logout_redirect_uri', `${base}/signin`);
  return NextResponse.json({ url: url.toString() });
}
export const dynamic = 'force-dynamic';
