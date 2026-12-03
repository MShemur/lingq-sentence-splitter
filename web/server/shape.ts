// JSON shapes the apps expect from LingQ (only the fields they read), built from our D1 rows.
import { mediaUrl } from './media'

export interface CourseRow {
  id: number; lang: string; title: string; description: string; level: number
  image_key: string | null; created: string | null; used: string | null
}

export interface LessonRow {
  id: number; lang: string; course_id: number | null; title: string; level: number; pos: number
  image_key: string | null; audio_key: string | null; duration: number; word_count: number
  paragraphs: string; created: string | null; opened: string | null
}

export function courseJson(req: Request, c: CourseRow, lessonsCount = 0) {
  return {
    id: c.id, title: c.title, description: c.description ?? '', level: c.level ?? 1,
    imageUrl: mediaUrl(req, c.image_key), lessonsCount,
  }
}

// LingQ names lesson levels in lists and GET lessons/{id}/ (the editor keeps the number 1..6).
const LEVELS = ['Beginner 1', 'Beginner 2', 'Intermediate 1', 'Intermediate 2', 'Advanced 1', 'Advanced 2']
const levelName = (n: number | null | undefined) => LEVELS[(n ?? 0) - 1] ?? ''

/** Lesson as in LingQ's lessons lists, search results and GET lessons/{id}/. */
export function lessonJson(req: Request, l: LessonRow, courseTitle = '') {
  return {
    id: l.id, title: l.title, imageUrl: mediaUrl(req, l.image_key), level: levelName(l.level),
    wordCount: l.word_count ?? 0, newWordsCount: 0, collection: l.course_id, collectionId: l.course_id,
    collectionTitle: courseTitle, audioUrl: mediaUrl(req, l.audio_key), duration: l.duration ?? 0,
    audioPending: false, status: 'P', pos: l.pos ?? 0, openDate: l.opened, created: l.created,
  }
}

/** Words in a text (for wordCount). */
export const countWords = (t: string) => (t.match(/[\p{L}\p{N}]+/gu) ?? []).length
