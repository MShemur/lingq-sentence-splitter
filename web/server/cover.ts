// Free cover photos for lessons: a search on Openverse (Creative Commons photos, mostly Flickr), then Wikimedia
// Commons. Done on the server: neither site sends CORS headers for the browser, and both apps use one code.

const UA = 'langup-cover/1.0 (personal language app)'
const MAX_BYTES = 3 * 1024 * 1024

export interface Photo { data: ArrayBuffer; type: string }

async function getJson(url: string): Promise<any | null> {
  try {
    const r = await fetch(url, { headers: { 'User-Agent': UA, Accept: 'application/json' } })
    return r.ok ? await r.json() : null
  } catch {
    return null
  }
}

async function getImage(url: string): Promise<Photo | null> {
  try {
    const r = await fetch(url, { headers: { 'User-Agent': UA } })
    const type = (r.headers.get('Content-Type') ?? '').split(';')[0].trim().toLowerCase()
    if (!r.ok || !['image/jpeg', 'image/png', 'image/webp'].includes(type)) return null
    const data = await r.arrayBuffer()
    return data.byteLength > 1000 && data.byteLength <= MAX_BYTES ? { data, type } : null
  } catch {
    return null
  }
}

/** Openverse: landscape-ish photos first (covers are shown wide or square), its ~600 px thumbnail. */
async function openverse(q: string): Promise<Photo | null> {
  const u = 'https://api.openverse.org/v1/images/?' +
    new URLSearchParams({ q, page_size: '12', mature: 'false', category: 'photograph' }).toString()
  const d = await getJson(u)
  const list: any[] = Array.isArray(d?.results) ? d.results : []
  const good = (x: any) => typeof x?.thumbnail === 'string' && (x.width ?? 1) >= (x.height ?? 1) * 0.9
  const order = [...list.filter(good), ...list.filter((x) => !good(x))]
  for (const x of order.slice(0, 4)) {
    if (typeof x?.thumbnail !== 'string') continue
    const p = await getImage(x.thumbnail)
    if (p) return p
  }
  return null
}

/** Wikimedia Commons: files (bitmaps) matching the words, a 640 px thumbnail. */
async function commons(q: string): Promise<Photo | null> {
  const u = 'https://commons.wikimedia.org/w/api.php?' + new URLSearchParams({
    action: 'query', generator: 'search', gsrnamespace: '6', gsrsearch: `${q} filetype:bitmap`, gsrlimit: '6',
    prop: 'imageinfo', iiprop: 'url|mime|size', iiurlwidth: '640', format: 'json',
  }).toString()
  const d = await getJson(u)
  const pages: any[] = Object.values(d?.query?.pages ?? {})
  pages.sort((a, b) => (a.index ?? 0) - (b.index ?? 0))
  for (const p of pages.slice(0, 4)) {
    const url = p?.imageinfo?.[0]?.thumburl
    if (typeof url !== 'string') continue
    const ph = await getImage(url)
    if (ph) return ph
  }
  return null
}

/** A photo for the search words (null = none found). With several words and no hit, the first two words are tried. */
export async function findPhoto(query: string): Promise<Photo | null> {
  const q = query.replace(/\s+/g, ' ').trim()
  if (!q) return null
  const short = q.split(' ').slice(0, 2).join(' ')
  for (const w of short !== q ? [q, short] : [q]) {
    const p = (await openverse(w)) ?? (await commons(w))
    if (p) return p
  }
  return null
}
