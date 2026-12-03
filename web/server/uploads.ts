// Chunked uploads to R2 (multipart) for files above the 100 MB request limit of Cloudflare (e.g. 400 MB podcast audio).
// Flow: POST /api/uploads/ -> PUT /api/uploads/{key}/{part}/?uploadId= (parts 1..n-1 exactly 50 MiB, last one may be smaller)
//       -> POST /api/uploads/{key}/complete/ -> POST lessons/import/ with audioKey = key.
// DELETE /api/uploads/{key}/?uploadId= aborts an unfinished upload.

import type { Env } from './util'
import { fail, json, num, readBody, str } from './util'
import { KEY_RE, extFromName, mediaContentType, newMediaKey, pickExt } from './media'

const UPLOADS_RE = /^\/api\/uploads\/?$/
const COMPLETE_RE = /^\/api\/uploads\/([^/]+)\/complete\/?$/
const PART_RE = /^\/api\/uploads\/([^/]+)\/([^/]+)\/?$/
const KEY_PATH_RE = /^\/api\/uploads\/([^/]+)\/?$/
const METHOD_NOT_ALLOWED = 'Method not allowed.'
const MAX_PART = 10000

async function start(req: Request, env: Env): Promise<Response> {
  const body = await readBody(req)
  const name = str(body.name).trim()
  const type = str(body.type).trim().toLowerCase()
  const ext = pickExt(undefined, name ? extFromName(name) : undefined, type)
  const key = newMediaKey(ext)
  const contentType = mediaContentType(type || undefined, ext)
  const upload = await env.MEDIA.createMultipartUpload(key, { httpMetadata: { contentType } })
  return json({ key, uploadId: upload.uploadId })
}

async function putPart(req: Request, env: Env, key: string, partText: string, url: URL): Promise<Response> {
  if (!KEY_RE.test(key)) return fail(404, 'Not found.')
  const part = /^\d+$/.test(partText) ? Number(partText) : NaN
  if (!Number.isInteger(part) || part < 1 || part > MAX_PART) return fail(400, 'partNumber must be 1..10000.')
  const uploadId = url.searchParams.get('uploadId') ?? ''
  if (!uploadId) return fail(400, 'uploadId is required.')

  const bytes = await req.arrayBuffer()
  const uploaded = await env.MEDIA.resumeMultipartUpload(key, uploadId).uploadPart(part, bytes)
  return json({ part: uploaded.partNumber, etag: uploaded.etag })
}

async function complete(req: Request, env: Env, key: string): Promise<Response> {
  if (!KEY_RE.test(key)) return fail(404, 'Not found.')
  const body = await readBody(req)
  const uploadId = str(body.uploadId)
  if (!uploadId) return fail(400, 'uploadId is required.')
  if (!Array.isArray(body.parts) || body.parts.length === 0) return fail(400, 'parts must be a non-empty array.')

  const parts: R2UploadedPart[] = []
  for (const item of body.parts) {
    const rec = (typeof item === 'object' && item !== null ? item : {}) as Record<string, unknown>
    const partNumber = num(rec.part, NaN)
    const etag = str(rec.etag)
    if (!Number.isInteger(partNumber) || partNumber < 1 || partNumber > MAX_PART || !etag) {
      return fail(400, 'Bad parts.')
    }
    parts.push({ partNumber, etag })
  }
  parts.sort((a, b) => a.partNumber - b.partNumber)

  const obj = await env.MEDIA.resumeMultipartUpload(key, uploadId).complete(parts)
  return json({ key, size: obj.size })
}

async function abort(env: Env, key: string, url: URL): Promise<Response> {
  if (!KEY_RE.test(key)) return fail(404, 'Not found.')
  const uploadId = url.searchParams.get('uploadId') ?? ''
  if (!uploadId) return fail(400, 'uploadId is required.')
  try {
    await env.MEDIA.resumeMultipartUpload(key, uploadId).abort()
  } catch {
    // ignore: an already finished or aborted upload is fine
  }
  return new Response(null, { status: 204 })
}

export async function uploads(req: Request, env: Env, path: string, url: URL): Promise<Response | null> {
  if (!path.startsWith('/api/uploads')) return null
  let m: RegExpExecArray | null

  if (UPLOADS_RE.test(path)) {
    return req.method === 'POST' ? start(req, env) : fail(405, METHOD_NOT_ALLOWED)
  }
  if ((m = COMPLETE_RE.exec(path))) {
    return req.method === 'POST' ? complete(req, env, m[1]) : fail(405, METHOD_NOT_ALLOWED)
  }
  if ((m = PART_RE.exec(path))) {
    return req.method === 'PUT' ? putPart(req, env, m[1], m[2], url) : fail(405, METHOD_NOT_ALLOWED)
  }
  if ((m = KEY_PATH_RE.exec(path))) {
    return req.method === 'DELETE' ? abort(env, m[1], url) : fail(405, METHOD_NOT_ALLOWED)
  }
  return null
}
