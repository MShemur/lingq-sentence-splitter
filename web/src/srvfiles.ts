// Our own server's private file store (/srv/api/files/<path>): the copy of the PDF books and of their pictures, so
// that they are on every device of the account. Used only in server mode (isServer()) with a token; otherwise every
// function here is a no-op (null / [] / nothing). Paths: segments [A-Za-z0-9._-] joined by '/'.
// Failures throw; the callers that only keep a copy use inBackground() (a failure goes to the app log).
import { isServer } from './lingq'
import { prefs } from './settings'
import { logError } from './applog'

export interface SrvFile { path: string; size: number; uploaded: string }

/** The server token, or '' when the server copy is not in use. */
const token = (): string => (isServer() ? prefs.srvToken.value.trim() : '')

/** Whether the server copy is in use (server mode with a token). */
export const srvOn = (): boolean => !!token()

const fileUrl = (path: string) => '/srv/api/files/' + path.split('/').map(encodeURIComponent).join('/')
const listUrl = (prefix: string) => '/srv/api/files/?prefix=' + encodeURIComponent(prefix)

/** Stores [data] at [path] (replaces the file). */
export async function putFile(path: string, data: Blob | Uint8Array | string, type: string): Promise<void> {
  const t = token()
  if (!t) return
  const r = await fetch(fileUrl(path), {
    method: 'PUT',
    headers: { Authorization: `Token ${t}`, 'Content-Type': type || 'application/octet-stream' },
    body: data as BodyInit,
  })
  if (!r.ok) throw new Error(`PUT ${path}: HTTP ${r.status}`)
}

/** Stores [data] at [path] unless the server has a file there of the same size (no upload again). */
export async function putIfNew(path: string, data: Blob | Uint8Array, type: string): Promise<void> {
  if (!srvOn()) return
  const size = data instanceof Blob ? data.size : data.byteLength
  if ((await headFile(path)) === size) return
  await putFile(path, data, type)
}

/** The file's bytes as a Blob; null when the server has no such file (or no token). */
export async function getFile(path: string): Promise<Blob | null> {
  const t = token()
  if (!t) return null
  const r = await fetch(fileUrl(path), { headers: { Authorization: `Token ${t}` } })
  if (r.status === 404) return null
  if (!r.ok) throw new Error(`GET ${path}: HTTP ${r.status}`)
  return r.blob()
}

/** The file's size in bytes; null when there is no such file (or no token); -1 when the server did not say. */
export async function headFile(path: string): Promise<number | null> {
  const t = token()
  if (!t) return null
  const r = await fetch(fileUrl(path), { method: 'HEAD', headers: { Authorization: `Token ${t}` } })
  if (r.status === 404) return null
  if (!r.ok) throw new Error(`HEAD ${path}: HTTP ${r.status}`)
  return Number(r.headers.get('Content-Length') ?? -1)
}

/** The files under [prefix] (e.g. 'pdf/<doc>/'); [] when the server copy is not in use. */
export async function listFiles(prefix: string): Promise<SrvFile[]> {
  const t = token()
  if (!t) return []
  const r = await fetch(listUrl(prefix), { headers: { Authorization: `Token ${t}` } })
  if (!r.ok) throw new Error(`LIST ${prefix}: HTTP ${r.status}`)
  const j = await r.json()
  return Array.isArray(j?.files) ? j.files : []
}

/** Deletes one file (a missing one is fine). */
export async function delFile(path: string): Promise<void> {
  const t = token()
  if (!t) return
  const r = await fetch(fileUrl(path), { method: 'DELETE', headers: { Authorization: `Token ${t}` } })
  if (!r.ok && r.status !== 404) throw new Error(`DELETE ${path}: HTTP ${r.status}`)
}

/** Deletes every file under the directory [prefix] (given with its trailing '/'); returns how many went. */
export async function delPrefix(prefix: string): Promise<number> {
  const t = token()
  if (!t) return 0
  const r = await fetch(listUrl(prefix), { method: 'DELETE', headers: { Authorization: `Token ${t}` } })
  if (!r.ok) throw new Error(`DELETE ${prefix}: HTTP ${r.status}`)
  const j = await r.json().catch(() => null)
  return Number(j?.deleted ?? 0)
}

/** Runs [p] in the background: a failure only goes to the app log (the server copy is not needed on this device). */
export function inBackground(what: string, p: Promise<unknown>): void {
  p.catch((e) => logError('srv', `${what} ✗`, e))
}
