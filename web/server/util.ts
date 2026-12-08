// Shared helpers for the /srv/ server (Cloudflare Pages Function + D1 + R2).

import { SCHEMA } from './schema'

export interface Env {
  DB: D1Database
  MEDIA: R2Bucket
  SERVER_TOKEN: string
  /** «Войти через Google» (server/google.ts): the web OAuth client id and the account(s) let in. */
  GOOGLE_CLIENT_ID?: string
  ALLOWED_EMAIL?: string
}

// Our ids start here so they never collide with LingQ ids cached on the devices.
export const ID_BASE = 900000000

export function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { 'content-type': 'application/json; charset=utf-8' },
  })
}

export function fail(status: number, detail: string): Response {
  return json({ detail }, status)
}

// Constant-time string comparison (length difference still leaks, which is fine for a fixed-length token).
function safeEqual(a: string, b: string): boolean {
  let diff = a.length ^ b.length
  const n = Math.max(a.length, b.length)
  for (let i = 0; i < n; i++) {
    diff |= (a.charCodeAt(i) || 0) ^ (b.charCodeAt(i) || 0)
  }
  return diff === 0
}

export function authOk(req: Request, env: Env): boolean {
  const token = (env.SERVER_TOKEN ?? '').trim() // a pasted secret may carry a space or line break
  if (!token) return false
  const header = (req.headers.get('Authorization') ?? '').trim()
  return safeEqual(header, `Token ${token}`)
}

export async function readBody(req: Request): Promise<Record<string, unknown>> {
  const type = req.headers.get('content-type') ?? ''
  // multipart may carry binary audio: never read it as text
  if (type.includes('multipart/form-data') || type.includes('application/x-www-form-urlencoded')) {
    const form = await req.formData()
    const out: Record<string, unknown> = {}
    for (const [key, value] of form.entries()) out[key] = value
    return out
  }
  const text = await req.text()
  if (!text.trim()) return {}
  try {
    const parsed: unknown = JSON.parse(text)
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? (parsed as Record<string, unknown>) : {}
  } catch {
    return {}
  }
}

export function pageOf<T>(all: T[], url: URL): { count: number; next: string | null; previous: null; results: T[] } {
  const pageRaw = parseInt(url.searchParams.get('page') ?? '', 10)
  const sizeRaw = parseInt(url.searchParams.get('page_size') ?? '', 10)
  const page = Number.isFinite(pageRaw) && pageRaw >= 1 ? pageRaw : 1
  const pageSize = Number.isFinite(sizeRaw) && sizeRaw >= 1 ? Math.min(sizeRaw, 1000) : 25

  const start = (page - 1) * pageSize
  const results = all.slice(start, start + pageSize)

  let next: string | null = null
  if (start + pageSize < all.length) {
    const nextUrl = new URL(url.href)
    nextUrl.searchParams.set('page', String(page + 1))
    nextUrl.searchParams.set('page_size', String(pageSize))
    next = nextUrl.href
  }

  return { count: all.length, next, previous: null, results }
}

export function nowIso(): string {
  return new Date().toISOString()
}

export function num(v: unknown, def = 0): number {
  if (typeof v === 'number') return Number.isFinite(v) ? v : def
  if (typeof v === 'string' && v.trim() !== '') {
    const n = Number(v)
    return Number.isFinite(n) ? n : def
  }
  return def
}

export function str(v: unknown, def = ''): string {
  if (typeof v === 'string') return v
  if (typeof v === 'number' || typeof v === 'boolean') return String(v)
  return def
}

// Runs the schema once per isolate. Statements are split on ';' (D1 exec dislikes newlines).
let schemaReady: Promise<void> | null = null

export function ensureSchema(env: Env): Promise<void> {
  if (!schemaReady) {
    schemaReady = (async () => {
      const statements = SCHEMA.split(';')
        .map((s) => s.split('\n').filter((line) => !line.trim().startsWith('--')).join('\n').trim())
        .filter((s) => s.length > 0)
      for (const s of statements) {
        await env.DB.prepare(s).run()
      }
    })().catch((e) => {
      // Allow a retry on the next request if the schema run failed.
      schemaReady = null
      throw e
    })
  }
  return schemaReady
}
