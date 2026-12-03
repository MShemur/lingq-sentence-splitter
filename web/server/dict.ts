// Dictionary hints and machine translation for the /srv/ server.
// Table dict(lang, term, locale, text, source 'user'|'wikt'|'ai', count), see schema.sql.

import type { Env } from './util'
import { fail, json, readBody, str } from './util'

const MAX_HINTS = 12
const MAX_ITEMS = 5000
const CHUNK = 100
const GEMINI_URL = 'https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent' // same as DEFAULT_MODEL in src/settings.ts (2.5 is retired)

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

interface GeminiResponse {
  candidates?: { content?: { parts?: { text?: string }[] } }[]
}

export async function dict(req: Request, env: Env, path: string, url: URL): Promise<Response | null> {
  const search = /^\/api\/v2\/([^/]+)\/hints\/search\/?$/.exec(path)
  if (search) {
    return req.method === 'GET' ? hintsSearch(env, search[1], url) : fail(405, 'Method not allowed.')
  }

  const translateMatch = /^\/api\/v2\/([^/]+)\/translate\/?$/.exec(path)
  if (translateMatch) {
    return req.method === 'POST' ? translate(req, env, translateMatch[1]) : fail(405, 'Method not allowed.')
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

  let found: HintRow[] = rows.results ?? []

  if (found.length === 0 && env.GEMINI_API_KEY) {
    const variants = await aiVariants(env, lang, locale, term)
    if (variants.length > 0) {
      await env.DB.batch(
        variants.map((text) =>
          env.DB.prepare(
            `INSERT INTO dict (lang, term, locale, text, source, count)
             VALUES (?, ?, ?, ?, 'ai', 1)
             ON CONFLICT(lang, term, locale, text) DO NOTHING`,
          ).bind(lang, term, locale, text),
        ),
      )
      found = variants.map((text) => ({ text, count: 1, source: 'ai' }))
    }
  }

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

// POST /api/v2/{lang}/translate/ : body { source, target, text }
async function translate(req: Request, env: Env, lang: string): Promise<Response> {
  if (!env.GEMINI_API_KEY) {
    return fail(501, 'No translator on the server: use AI translation in the app.')
  }
  const body = await readBody(req)
  const source = str(body.source).trim() || lang
  const target = str(body.target).trim()
  const text = str(body.text).trim()
  if (!target || !text) return fail(400, 'target and text are required.')

  const prompt = `Translate from ${source} to ${target}. Answer with the translation only.\n\n${text}`
  const translated = await geminiText(env, prompt, false)
  // 501 (not 502): the apps then translate with their own AI instead of showing an error or retrying
  if (!translated || !translated.trim()) return fail(501, `Translation failed${lastGeminiError ? ': ' + lastGeminiError : '.'}`)
  return json({ translations: [{ translatedText: translated.trim() }] })
}

// Returns up to MAX_HINTS distinct translations from Gemini, or [] on any error.
export async function aiVariants(env: Env, lang: string, locale: string, term: string): Promise<string[]> {
  const prompt =
    `Give 3 to 5 common translations of the ${lang} word or phrase "${term}" into language "${locale}", ` +
    `most common first, short dictionary style (for nouns add nothing else). Answer only a JSON array of strings.`
  const text = await geminiText(env, prompt, true)
  if (!text) return []
  try {
    const parsed: unknown = JSON.parse(text)
    if (!Array.isArray(parsed)) return []
    const out: string[] = []
    for (const v of parsed) {
      if (typeof v !== 'string') continue
      const t = v.trim()
      if (t && !out.includes(t)) out.push(t)
    }
    return out.slice(0, MAX_HINTS)
  } catch {
    return []
  }
}

// One Gemini generateContent call. Returns the text of the first candidate, or null on any failure.
// Gemini's own reason of the last failure (status + its message, never the key), shown in the 502 detail.
let lastGeminiError = ''

async function geminiText(env: Env, prompt: string, asJson: boolean): Promise<string | null> {
  const key = (env.GEMINI_API_KEY ?? '').trim()
  if (!key) return null
  lastGeminiError = ''
  // Little "thinking": flash answers short requests much faster (same as the apps, src/gemini.ts).
  // 'minimal' is refused by gemini-3.8-flash; without any level it thinks long (timeouts seen), so 'low'.
  const generationConfig: Record<string, unknown> = { temperature: 0.2, thinkingConfig: { thinkingLevel: 'low' } }
  if (asJson) generationConfig.responseMimeType = 'application/json'
  try {
    let res: Response | null = null
    let retried = false
    for (let attempt = 0; attempt < 3; attempt++) {
      res = await fetch(GEMINI_URL, {
        method: 'POST',
        headers: { 'content-type': 'application/json', 'x-goog-api-key': key },
        body: JSON.stringify({ contents: [{ parts: [{ text: prompt }] }], generationConfig }),
        signal: AbortSignal.timeout(25000),
      })
      if (res.ok) break
      if (res.status === 400 && generationConfig.thinkingConfig) {
        // a model that does not know the thinking option: try once without it
        const err = (await res.clone().json().catch(() => null)) as { error?: { message?: string } } | null
        if (/hink/i.test(err?.error?.message ?? '')) { delete generationConfig.thinkingConfig; continue }
      }
      // overloaded / rate limited: one more try after a short pause
      if ((res.status === 429 || res.status >= 500) && !retried) {
        retried = true
        await new Promise((r) => setTimeout(r, 1500))
        continue
      }
      break
    }
    if (!res) return null
    if (!res.ok) {
      const err = (await res.json().catch(() => null)) as { error?: { message?: string } } | null
      lastGeminiError = `Gemini ${res.status} ${(err?.error?.message ?? '').slice(0, 200)}`.trim()
      return null
    }
    const data = (await res.json()) as GeminiResponse
    const parts = data.candidates?.[0]?.content?.parts ?? []
    return parts.map((p) => p.text ?? '').join('')
  } catch (e) {
    lastGeminiError = `Gemini: ${String(e).slice(0, 120)}`
    return null
  }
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
