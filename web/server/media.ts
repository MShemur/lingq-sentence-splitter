import type { Env } from './util';
import { markAudioUsed } from './cleanup';

export const KEY_RE = /^[0-9a-f]{32}\.[a-z0-9]{1,5}$/;
const EXT_RE = /^[a-z0-9]{1,5}$/;

const EXT_BY_TYPE: Record<string, string> = {
  'audio/mpeg': 'mp3',
  'audio/mp4': 'm4a',
  'audio/x-m4a': 'm4a',
  'audio/ogg': 'ogg',
  'audio/wav': 'wav',
  'audio/webm': 'webm',
  'image/jpeg': 'jpg',
  'image/png': 'png',
  'image/webp': 'webp',
};

export const TYPE_BY_EXT: Record<string, string> = {
  mp3: 'audio/mpeg',
  m4a: 'audio/mp4',
  ogg: 'audio/ogg',
  wav: 'audio/wav',
  webm: 'audio/webm',
  jpg: 'image/jpeg',
  png: 'image/png',
  webp: 'image/webp',
};

const CORS_HEADERS: Record<string, string> = { 'Access-Control-Allow-Origin': '*' };

function randomHex(): string {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

export function extFromName(name: string): string | undefined {
  const dot = name.lastIndexOf('.');
  if (dot < 0) return undefined;
  const ext = name.slice(dot + 1).toLowerCase();
  return EXT_RE.test(ext) ? ext : undefined;
}

function isFileLike(data: File | Blob | ArrayBuffer): data is File | Blob {
  return typeof Blob !== 'undefined' && data instanceof Blob;
}

/** Picks the file extension: given ext, else file name, else MIME type (file, then contentType), else 'bin'. */
export function pickExt(givenExt: string | undefined, fileExt: string | undefined, fileType: string, contentType?: string): string {
  if (givenExt && EXT_RE.test(givenExt)) return givenExt;
  if (fileExt) return fileExt;
  // multipart uploads arrive as File named "blob": take the extension from the MIME type
  if (Object.prototype.hasOwnProperty.call(EXT_BY_TYPE, fileType)) return EXT_BY_TYPE[fileType];
  if (contentType && EXT_BY_TYPE[contentType]) return EXT_BY_TYPE[contentType];
  return 'bin';
}

/** Content type stored with a media object. */
export function mediaContentType(fileType: string | undefined, ext: string): string {
  return fileType || TYPE_BY_EXT[ext] || 'application/octet-stream';
}

/** Random unguessable media key with the given extension. */
export function newMediaKey(ext: string): string {
  return `${randomHex()}.${ext}`;
}

/** Stores bytes in R2 under a random unguessable key and returns the key. */
export async function putMedia(
  env: Env,
  data: File | Blob | ArrayBuffer,
  contentType?: string,
  ext?: string,
): Promise<string> {
  let fileType = '';
  let fileExt: string | undefined;
  if (isFileLike(data)) {
    fileType = data.type || '';
    if (typeof File !== 'undefined' && data instanceof File) {
      fileExt = extFromName(data.name);
    }
  }

  const givenExt = ext ? ext.replace(/^\./, '').toLowerCase() : undefined;
  const finalExt = pickExt(givenExt, fileExt, fileType, contentType);
  const type = mediaContentType(fileType || contentType, finalExt);
  const buffer = isFileLike(data) ? await data.arrayBuffer() : data;
  const key = newMediaKey(finalExt);
  await env.MEDIA.put(key, buffer, { httpMetadata: { contentType: type } });
  return key;
}

/** Public URL of a stored media key, or null for an empty key. */
export function mediaUrl(req: Request, key: string | null | undefined): string | null {
  if (!key) return null;
  return `${new URL(req.url).origin}/srv/media/${key}`;
}

/** Deletes a media object; empty keys are ignored, errors are swallowed. */
export async function deleteMedia(env: Env, key: string | null | undefined): Promise<void> {
  if (!key) return;
  try {
    await env.MEDIA.delete(key);
  } catch {
    // ignore: a leftover object is not fatal
  }
}

function plain(status: number, message: string, extra?: Record<string, string>): Response {
  return new Response(message, {
    status,
    headers: { 'Content-Type': 'text/plain; charset=utf-8', ...CORS_HEADERS, ...extra },
  });
}

function baseHeaders(contentType: string): Headers {
  const h = new Headers();
  h.set('Content-Type', contentType);
  h.set('Accept-Ranges', 'bytes');
  h.set('Cache-Control', 'public, max-age=31536000, immutable');
  h.set('Access-Control-Allow-Origin', '*');
  return h;
}

type ByteRange = { start: number; end: number } | 'unsatisfiable' | null;

/**
 * Parses a single "bytes=a-b", "bytes=a-" or "bytes=-n" range.
 * Returns null when there is no usable Range header (serve the full body),
 * 'unsatisfiable' when the range cannot be served.
 */
function parseRange(header: string | null, size: number): ByteRange {
  if (!header || !header.startsWith('bytes=')) return null;
  const spec = header.slice('bytes='.length).trim();
  if (spec.includes(',')) return null; // multiple ranges: fall back to full body
  const m = /^(\d*)-(\d*)$/.exec(spec);
  if (!m || (m[1] === '' && m[2] === '')) return null;

  if (size === 0) return 'unsatisfiable';

  if (m[1] === '') {
    // suffix range: last n bytes
    const n = parseInt(m[2], 10);
    if (n === 0) return 'unsatisfiable';
    return { start: Math.max(0, size - n), end: size - 1 };
  }

  const start = parseInt(m[1], 10);
  if (start >= size) return 'unsatisfiable';
  let end = m[2] === '' ? size - 1 : parseInt(m[2], 10);
  if (end > size - 1) end = size - 1;
  if (end < start) return 'unsatisfiable';
  return { start, end };
}

/** Serves a media object publicly (keys are unguessable), with HTTP Range support. [bg] runs work after the
 *  answer (ctx.waitUntil); used to mark lesson audio as played for the clean-up. */
export async function mediaGet(req: Request, env: Env, key: string, bg?: (p: Promise<unknown>) => void): Promise<Response> {
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    return plain(405, 'Method Not Allowed', { Allow: 'GET, HEAD' });
  }
  if (!KEY_RE.test(key)) return plain(404, 'Not found');

  const head = await env.MEDIA.head(key);
  if (!head) return plain(404, 'Not found');

  const size = head.size;
  const contentType = head.httpMetadata?.contentType || 'application/octet-stream';
  const headers = baseHeaders(contentType);
  const range = parseRange(req.headers.get('Range'), size);
  const isHead = req.method === 'HEAD';
  // playback start of lesson audio counts as use (see cleanup.ts); later range requests of the same play do not
  if (bg && !isHead && /^(audio|video)\//.test(contentType) && (!range || (range !== 'unsatisfiable' && range.start === 0))) {
    bg(markAudioUsed(env, key));
  }

  if (range === 'unsatisfiable') {
    headers.set('Content-Range', `bytes */${size}`);
    headers.set('Content-Length', '0');
    return new Response(null, { status: 416, headers });
  }

  if (range) {
    const length = range.end - range.start + 1;
    headers.set('Content-Range', `bytes ${range.start}-${range.end}/${size}`);
    headers.set('Content-Length', String(length));
    if (isHead) return new Response(null, { status: 206, headers });

    const part = await env.MEDIA.get(key, { range: { offset: range.start, length } });
    if (!part) return plain(404, 'Not found');
    return new Response(part.body, { status: 206, headers });
  }

  headers.set('Content-Length', String(size));
  if (isHead) return new Response(null, { status: 200, headers });

  const obj = await env.MEDIA.get(key);
  if (!obj) return plain(404, 'Not found');
  return new Response(obj.body, { status: 200, headers });
}
