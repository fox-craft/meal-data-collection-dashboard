import type { NextAuthOptions } from 'next-auth';
import KeycloakProvider from 'next-auth/providers/keycloak';
import CredentialsProvider from 'next-auth/providers/credentials';
import { SignJWT } from 'jose';

/**
 * Single sign-on with Keycloak (OpenID Connect, authorization code flow). The access token stays on the
 * server: the browser talks to /api/backend/*, which forwards to the Spring Boot API with the token.
 *
 * DEV_AUTH_SECRET (development only) adds a local sign-in that mints HS256 tokens the API accepts in its
 * 'dev' profile, so the UI can be run without Keycloak. Never set it in production.
 */
const issuer = process.env.KEYCLOAK_ISSUER ?? 'http://localhost/keycloak/realms/icca';
// The browser uses the public issuer; this server may reach Keycloak by a shorter, internal address.
const oidc = `${process.env.KEYCLOAK_INTERNAL_ISSUER ?? issuer}/protocol/openid-connect`;
const devSecret = process.env.DEV_AUTH_SECRET;

type TokenSet = { provider?: string; accessToken?: string; refreshToken?: string; idToken?: string; expiresAt?: number; error?: string };

async function refreshAccessToken(token: TokenSet): Promise<TokenSet> {
  try {
    const res = await fetch(`${oidc}/token`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({
        grant_type: 'refresh_token',
        client_id: process.env.KEYCLOAK_CLIENT_ID ?? 'icca-web',
        client_secret: process.env.KEYCLOAK_CLIENT_SECRET ?? '',
        refresh_token: token.refreshToken ?? '',
      }),
    });
    const data = await res.json();
    if (!res.ok) throw data;
    return {
      ...token,
      accessToken: data.access_token,
      idToken: data.id_token ?? token.idToken,
      refreshToken: data.refresh_token ?? token.refreshToken,
      expiresAt: Math.floor(Date.now() / 1000) + (data.expires_in ?? 300),
      error: undefined,
    };
  } catch {
    return { ...token, error: 'RefreshAccessTokenError' };
  }
}

async function devToken(user: { id: string; name: string; role: string; conservancy?: string }) {
  const now = Math.floor(Date.now() / 1000);
  return new SignJWT({
    preferred_username: user.id,
    name: user.name,
    realm_access: { roles: [user.role] },
    ...(user.conservancy ? { conservancy: user.conservancy } : {}),
  })
    .setProtectedHeader({ alg: 'HS256' })
    .setSubject(`dev-${user.id}`)
    .setIssuedAt(now)
    .setExpirationTime(now + 8 * 3600)
    .sign(new TextEncoder().encode(devSecret));
}

const providers: NextAuthOptions['providers'] = [
  KeycloakProvider({
    clientId: process.env.KEYCLOAK_CLIENT_ID ?? 'icca-web',
    clientSecret: process.env.KEYCLOAK_CLIENT_SECRET ?? '',
    issuer,
    // endpoints are listed instead of discovered, so that only the browser needs the public address
    wellKnown: undefined,
    authorization: { url: `${issuer}/protocol/openid-connect/auth`, params: { scope: 'openid email profile' } },
    token: `${oidc}/token`,
    userinfo: `${oidc}/userinfo`,
    jwks_endpoint: `${oidc}/certs`,
  }),
];

if (devSecret) {
  providers.push(
    CredentialsProvider({
      id: 'dev',
      name: 'Development sign-in',
      credentials: { username: {}, role: {}, conservancy: {} },
      async authorize(c) {
        if (!c?.username || !c.role) return null;
        return { id: c.username, name: c.username, role: c.role, conservancy: c.conservancy || undefined } as never;
      },
    }),
  );
}

export const authOptions: NextAuthOptions = {
  providers,
  session: { strategy: 'jwt', maxAge: 8 * 3600 },
  pages: { signIn: '/signin' },
  callbacks: {
    async jwt({ token, account, user }) {
      const t = token as typeof token & TokenSet;
      if (account?.provider === 'keycloak') {
        t.provider = 'keycloak';
        t.accessToken = account.access_token;
        t.refreshToken = account.refresh_token;
        t.idToken = account.id_token;
        t.expiresAt = account.expires_at;
        return t;
      }
      if (account?.provider === 'dev' && user) {
        const u = user as unknown as { id: string; name: string; role: string; conservancy?: string };
        t.accessToken = await devToken(u);
        t.expiresAt = Math.floor(Date.now() / 1000) + 8 * 3600;
        return t;
      }
      // The browser polls the session every minute while the app is open (see Providers), so refreshing a little
      // ahead of expiry keeps the token the API proxy reads from the cookie always valid.
      if (t.expiresAt && Date.now() / 1000 < t.expiresAt - 90) return t;
      if (!t.refreshToken) return t;
      return { ...t, ...(await refreshAccessToken(t)) };
    },
    async session({ session, token }) {
      const t = token as typeof token & TokenSet;
      Object.assign(session, { error: t.error, provider: t.provider });
      return session;                       // the access token is deliberately not exposed to the browser
    },
  },
};

export const keycloakIssuer = issuer;
export const devAuthEnabled = Boolean(devSecret);
