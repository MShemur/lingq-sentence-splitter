-- SQL schema for the /srv/ server (D1 / SQLite). Idempotent.
-- Keep in sync with schema.ts (SCHEMA constant).

CREATE TABLE IF NOT EXISTS courses (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  lang TEXT NOT NULL,
  title TEXT NOT NULL,
  description TEXT DEFAULT '',
  level INTEGER DEFAULT 1,
  image_key TEXT,
  created TEXT,
  used TEXT
);

CREATE TABLE IF NOT EXISTS lessons (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  lang TEXT NOT NULL,
  course_id INTEGER,
  title TEXT NOT NULL,
  level INTEGER DEFAULT 1,
  pos INTEGER DEFAULT 0,
  image_key TEXT,
  audio_key TEXT,
  duration INTEGER DEFAULT 0,
  word_count INTEGER DEFAULT 0,
  paragraphs TEXT NOT NULL DEFAULT '[]',
  created TEXT,
  opened TEXT
);

CREATE INDEX IF NOT EXISTS lessons_course_pos ON lessons(course_id, pos);
CREATE INDEX IF NOT EXISTS lessons_lang_opened ON lessons(lang, opened);

CREATE TABLE IF NOT EXISTS dict (
  lang TEXT NOT NULL,
  term TEXT NOT NULL,
  locale TEXT NOT NULL,
  text TEXT NOT NULL,
  source TEXT NOT NULL DEFAULT 'user',
  count INTEGER DEFAULT 1,
  PRIMARY KEY(lang, term, locale, text)
);

CREATE INDEX IF NOT EXISTS dict_lang_term_locale ON dict(lang, term, locale);

CREATE TABLE IF NOT EXISTS meta (
  k TEXT PRIMARY KEY,
  v TEXT
);

CREATE TABLE IF NOT EXISTS audio_use (
  key TEXT PRIMARY KEY,
  t TEXT
);

-- Our ids start at 900000000 so they never collide with LingQ ids cached on devices.
INSERT INTO sqlite_sequence(name, seq) SELECT 'courses', 900000000 WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name='courses');
INSERT INTO sqlite_sequence(name, seq) SELECT 'lessons', 900000000 WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name='lessons');
