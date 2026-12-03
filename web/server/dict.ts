// Dictionary hints and machine translation for the /srv/ server.
// Table dict(lang, term, locale, text, source 'user'|'wikt'|'ai', count), see schema.sql.

import type { Env } from './util'
import { fail, json, readBody, str } from './util'

const MAX_HINTS = 12
const MAX_ITEMS = 5000
const CHUNK = 100

export function normTerm(s: string): string {
  return s
    .trim()
    .toLowerCase()
    .replace(/\s+/g, ' ')
    .replace(/^[^\p{L}\p{N}]+|[^\p{L}\p{N}]+$/gu, '')
}

interface HintRow {
  text: string
  count: number
  source: string
}

interface Pair {
  term: string
  text: string
}

export async function dict(req: Request, env: Env, path: string, url: URL): Promise<Response | null> {
  const search = /^\/api\/v2\/([^/]+)\/hints\/search\/?$/.exec(path)
  if (search) {
    return req.method === 'GET' ? hintsSearch(env, search[1], url) : fail(405, 'Method not allowed.')
  }

  const translateMatch = /^\/api\/v2\/([^/]+)\/translate\/?$/.exec(path)
  if (translateMatch) {
    return req.method === 'POST' ? translate() : fail(405, 'Method not allowed.')
  }

  if (/^\/api\/dict\/?$/.test(path)) {
    return req.method === 'POST' ? upsertUser(req, env) : fail(405, 'Method not allowed.')
  }

  if (/^\/api\/dict\/import\/?$/.test(path)) {
    return req.method === 'POST' ? importBulk(req, env) : fail(405, 'Method not allowed.')
  }

  return null
}

// GET /api/v2/{lang}/hints/search/?term=..&locale=..
async function hintsSearch(env: Env, lang: string, url: URL): Promise<Response> {
  const locale = (url.searchParams.get('locale') ?? '').trim()
  const term = normTerm(url.searchParams.get('term') ?? '')
  if (!term || !locale) return json([])

  const rows = await env.DB.prepare(
    `SELECT text, count, source FROM dict
     WHERE lang = ? AND term = ? AND locale = ?
     ORDER BY (source = 'user') DESC, count DESC
     LIMIT ?`,
  )
    .bind(lang, term, locale, MAX_HINTS)
    .all<HintRow>()

  const found: HintRow[] = rows.results ?? []

  return json(
    found.map((r) => ({
      text: r.text,
      flagged: false,
      popularity: r.count,
      source: r.source,
    })),
  )
}

// POST /api/dict/ : body { lang, term, locale, text } or { lang, locale, items: [{term, text}] }
async function upsertUser(req: Request, env: Env): Promise<Response> {
  const body = await readBody(req)
  const lang = str(body.lang).trim()
  const locale = str(body.locale).trim()
  if (!lang || !locale) return fail(400, 'lang and locale are required.')

  const items = Array.isArray(body.items)
    ? toPairs(body.items)
    : toPairs([{ term: body.term, text: body.text }])
  if (items.length === 0) return fail(400, 'No valid term/text pairs.')
  if (items.length > MAX_ITEMS) return fail(400, `Too many items (max ${MAX_ITEMS}).`)

  for (let i = 0; i < items.length; i += CHUNK) {
    await env.DB.batch(
      items.slice(i, i + CHUNK).map((p) =>
        env.DB.prepare(
          `INSERT INTO dict (lang, term, locale, text, source, count)
           VALUES (?, ?, ?, ?, 'user', 1)
           ON CONFLICT(lang, term, locale, text) DO UPDATE SET count = count + 1, source = 'user'`,
        ).bind(lang, p.term, locale, p.text),
      ),
    )
  }
  return json({ ok: true, n: items.length })
}

// POST /api/dict/import/ : body { lang, locale, source: 'wikt', items: [{term, text}] }
async function importBulk(req: Request, env: Env): Promise<Response> {
  const body = await readBody(req)
  const lang = str(body.lang).trim()
  const locale = str(body.locale).trim()
  const source = str(body.source, 'wikt').trim()
  if (!lang || !locale) return fail(400, 'lang and locale are required.')
  if (source !== 'wikt') return fail(400, "source must be 'wikt'.")
  if (!Array.isArray(body.items)) return fail(400, 'items must be an array.')
  if (body.items.length > MAX_ITEMS) return fail(400, `Too many items (max ${MAX_ITEMS}).`)

  const items = toPairs(body.items)
  for (let i = 0; i < items.length; i += CHUNK) {
    await env.DB.batch(
      items.slice(i, i + CHUNK).map((p) =>
        env.DB.prepare(
          `INSERT INTO dict (lang, term, locale, text, source, count)
           VALUES (?, ?, ?, ?, 'wikt', 1)
           ON CONFLICT(lang, term, locale, text) DO NOTHING`,
        ).bind(lang, p.term, locale, p.text),
      ),
    )
  }
  return json({ ok: true, n: items.length })
}

// POST /api/v2/{lang}/translate/ : the server has no translator (the apps translate with their own AI on 501).
function translate(): Response {
  return fail(501, 'No translator on the server: use AI translation in the app.')
}

// Keeps only objects with a non-empty normalised term and a non-empty text.
function toPairs(list: unknown[]): Pair[] {
  const out: Pair[] = []
  for (const raw of list) {
    if (!raw || typeof raw !== 'object') continue
    const o = raw as Record<string, unknown>
    const term = normTerm(str(o.term))
    const text = str(o.text).trim()
    if (term && text) out.push({ term, text })
  }
  return out
}
