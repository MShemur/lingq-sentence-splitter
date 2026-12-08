// «Войти через Google» instead of pasting the server token (one user: the owner).
// GET  /api/auth/config  -> { clientId }            (no token needed; the client id is public)
// POST /api/auth/google  { idToken } -> { token }   (the Google ID token of the allowed account gives SERVER_TOKEN)
// Settings (Cloudflare Pages -> Variables): GOOGLE_CLIENT_ID = the "Web application" OAuth client id,
// ALLOWED_EMAIL = the Google account(s) let in (comma separated). Without them the login answers 503.

import type { Env } from './util'
import { fail, json, readBody } from './util'

interface TokenInfo {
  aud?: string
  iss?: string
  exp?: string
  email?: string
  email_verified?: string | boolean
}

export async function googleAuth(req: Request, env: Env, path: string): Promise<Response | null> {
  if (path === '/api/auth/config' && req.method === 'GET') {
    return json({ clientId: (env.GOOGLE_CLIENT_ID ?? '').trim() })
  }
  if (path !== '/api/auth/google' || req.method !== 'POST') return null

  const clientId = (env.GOOGLE_CLIENT_ID ?? '').trim()
  const allowed = (env.ALLOWED_EMAIL ?? '').split(',').map((s) => s.trim().toLowerCase()).filter(Boolean)
  if (!clientId || !allowed.length) return fail(503, 'На сервере не заданы GOOGLE_CLIENT_ID и ALLOWED_EMAIL.')

  const idToken = String((await readBody(req)).idToken ?? '').trim()
  if (!idToken) return fail(400, 'Нет idToken.')

  // Google checks the signature and the expiry; we check whom it was made for and whose it is.
  const r = await fetch('https://oauth2.googleapis.com/tokeninfo?id_token=' + encodeURIComponent(idToken))
  if (!r.ok) return fail(401, 'Google не подтвердил вход.')
  const t = (await r.json()) as TokenInfo
  const now = Math.floor(Date.now() / 1000)
  const okIss = t.iss === 'accounts.google.com' || t.iss === 'https://accounts.google.com'
  const verified = t.email_verified === true || t.email_verified === 'true'
  if (t.aud !== clientId || !okIss || Number(t.exp ?? 0) < now || !verified) return fail(401, 'Google не подтвердил вход.')
  if (!allowed.includes((t.email ?? '').toLowerCase())) return fail(403, 'Этому аккаунту Google вход не разрешён.')

  return json({ token: env.SERVER_TOKEN.trim() })
}
