// Audio clean-up: lesson audio not used for AUDIO_DAYS is removed from R2 (the lesson text and translations stay,
// the lesson simply has no audio any more). "Used" = the lesson was opened (lessons.opened) or its audio was
// played (table audio_use; kept apart so playing does not move the lesson in the recent list); a lesson never opened counts from its import date. Pages Functions have no cron, so the
// clean-up runs at most once a day, in the background of an ordinary authorised request.
import type { Env } from './util'
import { deleteMedia } from './media'

export const AUDIO_DAYS = 30
const DAY_MS = 86_400_000
const BATCH = 200 // per daily run; a bigger backlog is cleared over the next days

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

    const cutoff = new Date(now - AUDIO_DAYS * DAY_MS).toISOString()
    const rows = await env.DB.prepare(
      // last use = the latest of: audio played, lesson opened, lesson imported ('' when none is known: kept)
      `SELECT l.id, l.audio_key FROM lessons l LEFT JOIN audio_use u ON u.key = l.audio_key
       WHERE l.audio_key IS NOT NULL
         AND MAX(COALESCE(u.t, ''), COALESCE(l.opened, ''), COALESCE(l.created, '')) <> ''
         AND MAX(COALESCE(u.t, ''), COALESCE(l.opened, ''), COALESCE(l.created, '')) < ?
       LIMIT ?`,
    )
      .bind(cutoff, BATCH)
      .all<{ id: number; audio_key: string }>()
    for (const r of rows.results ?? []) {
      // the key is cleared only if it is still the same (a new audio may have been uploaded meanwhile)
      await env.DB.prepare('UPDATE lessons SET audio_key = NULL WHERE id = ? AND audio_key = ?').bind(r.id, r.audio_key).run()
      // another lesson may share the object (not done today, but cheap to respect)
      const other = await env.DB.prepare('SELECT 1 AS x FROM lessons WHERE audio_key = ? LIMIT 1').bind(r.audio_key).first()
      if (!other) {
        await deleteMedia(env, r.audio_key)
        await env.DB.prepare('DELETE FROM audio_use WHERE key = ?').bind(r.audio_key).run()
      }
    }
  } catch {
    // clean-up is best effort; the next day tries again
  }
}
