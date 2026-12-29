import os
import sqlite3
from pathlib import Path
from typing import Any, Dict

from security import generate_token

# Keep user data outside the install binary folder so in-place upgrades NEVER wipe data!
if os.name == "nt":
    DATA_DIR = Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "CineLAN" / "data"
else:
    DATA_DIR = Path.home() / ".cinelan" / "data"

POSTER_DIR = DATA_DIR / "posters"
SUB_CACHE_DIR = DATA_DIR / "subtitles_cache"
DB_PATH = DATA_DIR / "cinelan.db"

DATA_DIR.mkdir(parents=True, exist_ok=True)
POSTER_DIR.mkdir(parents=True, exist_ok=True)
SUB_CACHE_DIR.mkdir(parents=True, exist_ok=True)


def get_conn() -> sqlite3.Connection:
    conn = sqlite3.connect(str(DB_PATH), check_same_thread=False)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON;")
    return conn


def init_db() -> None:
    conn = get_conn()
    cur = conn.cursor()
    cur.executescript(
        '''
        CREATE TABLE IF NOT EXISTS sources (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL,
            path TEXT NOT NULL UNIQUE,
            source_type TEXT NOT NULL DEFAULT 'pc',
            enabled INTEGER NOT NULL DEFAULT 1,
            last_seen TEXT,
            device_id TEXT
        );

        CREATE TABLE IF NOT EXISTS movies (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id INTEGER NOT NULL,
            title TEXT NOT NULL,
            original_title TEXT,
            year INTEGER,
            rating TEXT DEFAULT '',
            duration TEXT DEFAULT '',
            genres TEXT DEFAULT '',
            overview TEXT DEFAULT '',
            quality TEXT DEFAULT '',
            folder_path TEXT NOT NULL,
            video_file TEXT NOT NULL,
            file_path TEXT NOT NULL UNIQUE,
            file_size INTEGER DEFAULT 0,
            poster_file TEXT,
            tmdb_id TEXT,
            imdb_id TEXT,
            has_persian_sub INTEGER NOT NULL DEFAULT 0,
            favorite INTEGER NOT NULL DEFAULT 0,
            watch_later INTEGER NOT NULL DEFAULT 0,
            watched INTEGER NOT NULL DEFAULT 0,
            progress INTEGER NOT NULL DEFAULT 0,
            added_at TEXT DEFAULT CURRENT_TIMESTAMP,
            FOREIGN KEY (source_id) REFERENCES sources(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS subtitles (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            movie_id INTEGER NOT NULL,
            file_path TEXT NOT NULL,
            file_name TEXT NOT NULL,
            language TEXT DEFAULT 'unknown',
            encoding TEXT DEFAULT 'utf-8',
            source TEXT DEFAULT 'local',
            FOREIGN KEY (movie_id) REFERENCES movies(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS collections (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL UNIQUE
        );

        CREATE TABLE IF NOT EXISTS movie_collections (
            movie_id INTEGER NOT NULL,
            collection_id INTEGER NOT NULL,
            PRIMARY KEY (movie_id, collection_id),
            FOREIGN KEY (movie_id) REFERENCES movies(id) ON DELETE CASCADE,
            FOREIGN KEY (collection_id) REFERENCES collections(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS settings (
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL
        );
        '''
    )
    defaults = {
        "tmdb_api_key": "",
        "opensubtitles_api_key": "",
        "auto_sub_encoding": "1",
        "auto_download_persian_sub": "1",
        "mdns_enabled": "1",
        "server_name": "PC-HOME",
        "port": "8096",
        "default_player": "potplayer",
        "hero_date_offset": "0",
        "pairing_token": generate_token(),
    }
    for k, v in defaults.items():
        cur.execute("INSERT OR IGNORE INTO settings (key, value) VALUES (?, ?)", (k, v))

    # Safe migrations preserving existing data across upgrades!
    for col_def in (
        "media_type TEXT NOT NULL DEFAULT 'movie'",
        "series_name TEXT NOT NULL DEFAULT ''",
        "season_number INTEGER",
        "episode_number INTEGER",
        "custom_category TEXT NOT NULL DEFAULT ''",
    ):
        try:
            cur.execute(f"ALTER TABLE movies ADD COLUMN {col_def}")
        except Exception:
            pass

    conn.commit()
    conn.close()


def get_settings() -> Dict[str, str]:
    conn = get_conn()
    rows = conn.execute("SELECT key, value FROM settings").fetchall()
    conn.close()
    return {r["key"]: r["value"] for r in rows}


def update_settings(updates: Dict[str, Any]) -> Dict[str, str]:
    allowed_keys = {
        "tmdb_api_key",
        "opensubtitles_api_key",
        "auto_sub_encoding",
        "auto_download_persian_sub",
        "mdns_enabled",
        "server_name",
        "port",
        "default_player",
        "hero_date_offset",
    }
    conn = get_conn()
    for k, v in updates.items():
        if k not in allowed_keys:
            continue
        val = str(v).strip()
        if k in ("tmdb_api_key", "opensubtitles_api_key") and (not val or val.startswith("*")):
            continue
        conn.execute(
            "INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value=excluded.value",
            (k, val),
        )
    conn.commit()
    conn.close()
    return get_settings()
