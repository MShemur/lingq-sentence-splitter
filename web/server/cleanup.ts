// Audio clean-up: only when the storage is nearly full (R2 is free up to 10 GB). Then the lesson audio used longest
// ago is removed from R2 until the total is back under LOW_BYTES (the lesson text, translations and sentence times
// stay; the lesson simply has no audio any more). "Used" = the latest of: audio played (table audio_use; kept apart
// so playing does not move the lesson in the recent list), lesson opened (lessons.opened), lesson imported.
// Pages Functions have no cron, so the check runs at most once a day, in the background of an authorised request.
import type { Env } from './util'

const GB = 1024 ** 3
export const HIGH_BYTES = 8 * GB // start cleaning above this total (everything in R2: audio, pictures, PDF books)
export const LOW_BYTES = 7.5 * GB // and stop when the total is below this
const DAY_MS = 86_400_000
// D1/R2 calls per request are limited (50 on the free plan): a few lessons per run, the next run an hour later
const PER_RUN = 8

/** Marks the lesson owning this audio as used (called when its audio starts playing). */
export async function markAudioUsed(env: Env, key: string): Promise<void> {
  try {
    await env.DB.prepare('INSERT INTO audio_use (key, t) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET t = excluded.t')
      .bind(key, new Date().toISOString())
      .run()
  } catch {
    // a missed mark only means the audio may be cleaned a little earlier
  }
}

/** Runs the clean-up if the last run is more than a day ago. Never throws. */
export async function maybeCleanAudio(env: Env): Promise<void> {
  try {
    const now = Date.now()
    const last = await env.DB.prepare("SELECT v FROM meta WHERE k = 'audio_clean'").first<{ v: string }>()
    if (last && now - Date.parse(last.v) < DAY_MS) return
    // claim the run first, so parallel requests do not start it twice
    await env.DB.prepare("INSERT INTO meta (k, v) VALUES ('audio_clean', ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v")
      .bind(new Date(now).toISOString())
      .run()

    // total size of everything stored, and the size of each object
    const sizes = new Map<string, number>()
    let total = 0
    let cursor: string | undefined
    do {
      const page = await env.MEDIA.list({ cursor, limit: 1000 })
      for (const o of page.objects) { sizes.set(o.key, o.size); total += o.size }
      cursor = page.truncated ? page.cursor : undefined
    } while (cursor)
    if (total <= HIGH_BYTES) return

    // lesson audio, used longest ago first (unknown use = '' sorts first)
    const rows = await env.DB.prepare(
      `SELECT l.id, l.audio_key FROM lessons l LEFT JOIN audio_use u ON u.key = l.audio_key
       WHERE l.audio_key IS NOT NULL
       ORDER BY MAX(COALESCE(u.t, ''), COALESCE(l.opened, ''), COALESCE(l.created, '')) ASC`,
    ).all<{ id: number; audio_key: string }>()
    const list = rows.results ?? []
    // books and pictures alone over the limit: removing audio would not get there, so nothing is removed
    const audioBytes = [...new Set(list.map((r) => r.audio_key))].reduce((n, k) => n + (sizes.get(k) ?? 0), 0)
    if (total - audioBytes >= LOW_BYTES) return
    let done = 0
    for (const r of list) {
      if (total < LOW_BYTES) break
      if (done >= PER_RUN) {
        // more to do: let the next run come in an hour instead of a day
        await env.DB.prepare("UPDATE meta SET v = ? WHERE k = 'audio_clean'").bind(new Date(now - DAY_MS + 3_600_000).toISOString()).run()
        break
      }
      done++
      // another lesson may share the object (not done today, but cheap to respect): then only this link goes
      const shared = await env.DB.prepare('SELECT 1 AS x FROM lessons WHERE audio_key = ? AND id <> ? LIMIT 1')
        .bind(r.audio_key, r.id)
        .first()
      if (!shared) {
        // the object first: if R2 refuses, the lesson keeps its audio and the next run tries again
        try {
          await env.MEDIA.delete(r.audio_key)
        } catch {
          continue
        }
        total -= sizes.get(r.audio_key) ?? 0
      }
      // the key is cleared only if it is still the same (a new audio may have been uploaded meanwhile); both steps
      // in one batch, so a deleted object never stays linked from the lesson because of a half-done update
      await env.DB.batch([
        env.DB.prepare('UPDATE lessons SET audio_key = NULL WHERE id = ? AND audio_key = ?').bind(r.id, r.audio_key),
        env.DB.prepare('DELETE FROM audio_use WHERE key = ? AND NOT EXISTS (SELECT 1 FROM lessons WHERE audio_key = ?)').bind(r.audio_key, r.audio_key),
      ])
    }
  } catch {
    // clean-up is best effort; the next day tries again
  }
}
