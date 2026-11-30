// Private file store under /srv/api/files/ (behind the token check). Keys in R2: 'f/' + path.

import type { Env } from './util'
import { fail, json } from './util'

const BASE = '/api/files'
const KEY_PREFIX = 'f/'
const MAX_BYTES = 100 * 1024 * 1024
const MAX_PATH = 300
const LIST_CAP = 10000
const SEG_RE = /^[A-Za-z0-9._-]+$/

const TYPE_BY_EXT: Record<string, string> = {
  json: 'application/json',
  pdf: 'application/pdf',
  jpg: 'image/jpeg',
  png: 'image/png',
  webp: 'image/webp',
}

/** A file path: non-empty, segments [A-Za-z0-9._-]+ joined by '/', no '..', no leading '/'. */
function validPath(rest: string): boolean {
  if (!rest || rest.length > MAX_PATH || rest.startsWith('/')) return false
  for (const seg of rest.split('/')) {
    if (!SEG_RE.test(seg) || seg === '..') return false
  }
  return true
}

/** Same rules as validPath, but a trailing '/' is allowed (and an empty prefix is handled by the caller). */
function validPrefix(p: string): boolean {
  if (!p || p.length > MAX_PATH || p.startsWith('/')) return false
  const segs = p.split('/')
  const last = segs.length - 1
  for (let i = 0; i < segs.length; i++) {
    if (segs[i] === '' && i === last) continue
    if (!SEG_RE.test(segs[i]) || segs[i] === '..') return false
  }
  return true
}

function typeFor(rest: string, header: string | null): string {
  if (header && header.trim()) return header.trim()
  const name = rest.slice(rest.lastIndexOf('/') + 1)
  const dot = name.lastIndexOf('.')
  const ext = dot >= 0 ? name.slice(dot + 1).toLowerCase() : ''
  return TYPE_BY_EXT[ext] ?? 'application/octet-stream'
}

function quoteEtag(etag: string): string {
  return etag.startsWith('"') ? etag : `"${etag}"`
}

/** True when If-None-Match matches the current ETag (weak prefix and quotes ignored). */
function notModified(req: Request, etag: string): boolean {
  const header = req.headers.get('If-None-Match')
  if (!header) return false
  const bare = (t: string) => t.trim().replace(/^W\//, '').replace(/^"|"$/g, '')
  const want = bare(etag)
  return header.split(',').some((t) => {
    const v = t.trim()
    return v === '*' || bare(v) === want
  })
}

function safeDecode(s: string): string | null {
  try {
    return decodeURIComponent(s)
  } catch {
    return null
  }
}

async function listAll(env: Env, prefix: string, cap: number): Promise<R2Object[]> {
  const out: R2Object[] = []
  let cursor: string | undefined
  do {
    const page = await env.MEDIA.list({ prefix: KEY_PREFIX + prefix, cursor, limit: 1000 })
    for (const o of page.objects) {
      out.push(o)
      if (out.length >= cap) return out
    }
    cursor = page.truncated ? page.cursor : undefined
  } while (cursor)
  return out
}

async function putFile(req: Request, env: Env, rest: string): Promise<Response> {
  const declared = Number(req.headers.get('content-length') ?? '0')
  if (declared > MAX_BYTES) return fail(413, 'File too large.')
  const body = await req.arrayBuffer()
  if (body.byteLength > MAX_BYTES) return fail(413, 'File too large.')
  const contentType = typeFor(rest, req.headers.get('Content-Type'))
  await env.MEDIA.put(KEY_PREFIX + rest, body, { httpMetadata: { contentType } })
  return json({ path: rest, size: body.byteLength })
}

async function getFile(req: Request, env: Env, rest: string, isHead: boolean): Promise<Response> {
  const head = await env.MEDIA.head(KEY_PREFIX + rest)
  if (!head) return fail(404, 'Not found.')

  const headers = new Headers()
  headers.set('Content-Type', head.httpMetadata?.contentType || 'application/octet-stream')
  headers.set('Content-Length', String(head.size))
  headers.set('Cache-Control', 'private, no-cache')
  if (head.etag) headers.set('ETag', quoteEtag(head.etag))

  if (head.etag && notModified(req, head.etag)) {
    headers.delete('Content-Length')
    return new Response(null, { status: 304, headers })
  }
  if (isHead) return new Response(null, { status: 200, headers })

  const obj = await env.MEDIA.get(KEY_PREFIX + rest)
  if (!obj) return fail(404, 'Not found.')
  return new Response(obj.body, { status: 200, headers })
}

async function deleteFile(env: Env, rest: string): Promise<Response> {
  await env.MEDIA.delete(KEY_PREFIX + rest)
  return new Response(null, { status: 204 })
}

async function deletePrefix(env: Env, prefix: string): Promise<Response> {
  // Keys are collected first, then deleted, so the listing cursor is never invalidated.
  const objects = await listAll(env, prefix, Infinity)
  const CHUNK = 25
  for (let i = 0; i < objects.length; i += CHUNK) {
    await Promise.all(objects.slice(i, i + CHUNK).map((o) => env.MEDIA.delete(o.key)))
  }
  return json({ deleted: objects.length })
}

export async function files(req: Request, env: Env, path: string, url: URL): Promise<Response | null> {
  if (path !== BASE && !path.startsWith(BASE + '/')) return null

  const raw = path.slice(BASE.length + 1) // '' for '/api/files' and '/api/files/'
  const rest = raw === '' ? '' : safeDecode(raw)
  if (rest === null) return fail(400, 'Bad path.')

  if (rest === '') {
    if (req.method === 'GET') {
      const prefix = url.searchParams.get('prefix') ?? ''
      if (prefix !== '' && !validPrefix(prefix)) return fail(400, 'Bad path.')
      const objects = await listAll(env, prefix, LIST_CAP)
      return json({
        files: objects.map((o) => ({
          path: o.key.slice(KEY_PREFIX.length),
          size: o.size,
          uploaded: o.uploaded ? o.uploaded.toISOString() : null,
        })),
      })
    }
    if (req.method === 'DELETE') {
      // Only folder-style prefixes ('pdf/abc/') so that 'pdf/ab' cannot wipe 'pdf/abc/...'.
      const prefix = url.searchParams.get('prefix') ?? ''
      if (!prefix.endsWith('/') || !validPrefix(prefix)) return fail(400, 'Bad path.')
      return deletePrefix(env, prefix)
    }
    return fail(405, 'Method not allowed.')
  }

  if (!validPath(rest)) return fail(400, 'Bad path.')

  switch (req.method) {
    case 'PUT':
      return putFile(req, env, rest)
    case 'GET':
      return getFile(req, env, rest, false)
    case 'HEAD':
      return getFile(req, env, rest, true)
    case 'DELETE':
      return deleteFile(env, rest)
    default:
      return fail(405, 'Method not allowed.')
  }
}
