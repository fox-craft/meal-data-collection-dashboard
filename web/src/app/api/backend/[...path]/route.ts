import { getToken } from 'next-auth/jwt';
import { NextRequest, NextResponse } from 'next/server';

/**
 * Backend-for-frontend proxy: forwards /api/backend/<path> to the Spring Boot API at API_URL/api/<path>,
 * adding the user's access token from the server-side session.
 */
const API_URL = process.env.API_URL ?? 'http://localhost:8080';

async function proxy(req: NextRequest, { params }: { params: Promise<{ path: string[] }> }) {
  const token = await getToken({ req, secret: process.env.NEXTAUTH_SECRET });
  const accessToken = (token as { accessToken?: string } | null)?.accessToken;
  if (!accessToken) return NextResponse.json({ message: 'Not signed in' }, { status: 401 });

  const { path } = await params;
  const target = `${API_URL}/api/${path.map(encodeURIComponent).join('/')}${req.nextUrl.search}`;
  const init: RequestInit = {
    method: req.method,
    headers: { Authorization: `Bearer ${accessToken}`, Accept: 'application/json', 'Content-Type': 'application/json' },
    cache: 'no-store',
  };
  if (!['GET', 'HEAD'].includes(req.method)) init.body = await req.text();
  try {
    const res = await fetch(target, init);
    const body = await res.arrayBuffer();
    return new NextResponse(body.byteLength ? body : null, {
      status: res.status,
      headers: { 'Content-Type': res.headers.get('Content-Type') ?? 'application/json' },
    });
  } catch {
    return NextResponse.json({ message: 'The ICCA API is not reachable' }, { status: 502 });
  }
}

export const GET = proxy, POST = proxy, PUT = proxy, DELETE = proxy;
export const dynamic = 'force-dynamic';
