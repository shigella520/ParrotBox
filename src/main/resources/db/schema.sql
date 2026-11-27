CREATE TABLE IF NOT EXISTS settings (
    name TEXT PRIMARY KEY,
    value TEXT NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS api_client (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    key_prefix TEXT NOT NULL,
    key_hash TEXT NOT NULL UNIQUE,
    enabled INTEGER NOT NULL DEFAULT 1,
    created_at INTEGER NOT NULL,
    last_used_at INTEGER
);

CREATE TABLE IF NOT EXISTS page (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    token TEXT NOT NULL UNIQUE,
    client_id INTEGER,
    title TEXT NOT NULL,
    subtitle TEXT,
    markdown TEXT NOT NULL,
    source_name TEXT,
    source_url TEXT,
    image_style TEXT,
    status TEXT NOT NULL,
    cover_status TEXT NOT NULL,
    cover_job INTEGER NOT NULL DEFAULT 0,
    cover_key TEXT,
    cover_version INTEGER NOT NULL DEFAULT 0,
    cover_error TEXT,
    audio_status TEXT NOT NULL,
    audio_job INTEGER NOT NULL DEFAULT 0,
    audio_key TEXT,
    audio_format TEXT,
    audio_version INTEGER NOT NULL DEFAULT 0,
    audio_error TEXT,
    audio_truncated INTEGER NOT NULL DEFAULT 0,
    view_count INTEGER NOT NULL DEFAULT 0,
    expires_at INTEGER,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    revoked_at INTEGER
);

CREATE INDEX IF NOT EXISTS idx_page_client_created ON page (client_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_page_created ON page (created_at DESC);
