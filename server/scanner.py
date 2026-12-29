import os
import re
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

import requests

from db import POSTER_DIR, get_conn, get_settings
from subtitle_service import detect_encoding_and_language

VIDEO_EXTS = {".mkv", ".mp4", ".avi", ".mov", ".wmv", ".m4v", ".ts", ".webm"}
SUB_EXTS = {".srt", ".ass", ".ssa", ".vtt", ".sub"}
POSTER_NAMES = ("poster.jpg", "poster.png", "folder.jpg", "cover.jpg", "backdrop.jpg")
MAX_POSTER_BYTES = 8 * 1024 * 1024

QUALITY_RE = re.compile(r"\b(2160p|4k|1080p|720p|480p|hdr|web-dl|webdl|webrip|bluray|brrip|bdrip|dvdrip|hdrip|remux)\b", re.I)
YEAR_RE = re.compile(r"\b(19\d{2}|20\d{2})\b")
NOISE_RE = re.compile(
    r"\b(x264|x265|hevc|h264|h265|10bit|8bit|aac|ac3|dts|ddp5\.1|yts|rarbg|farsi|dubbed|subbed|softsub|psa|yify|evo|sparks|internal|extended|proper|repack|film2media|digimoviez|zarfilm|valamovie|mobomovies|avamovie|hexdownload)\b",
    re.I,
)

TMDB_GENRE_FA = {
    28: "اکشن", 12: "ماجراجویی", 16: "انیمیشن", 35: "کمدی", 80: "جنایی",
    99: "مستند", 18: "درام", 10751: "خانوادگی", 14: "فانتزی", 36: "تاریخی",
    27: "ترسناک", 10402: "موزیکال", 9648: "معمایی", 10749: "عاشقانه",
    878: "علمی‌تخیلی", 53: "هیجان‌انگیز", 10752: "جنگی", 37: "وسترن",
    10759: "اکشن و ماجراجویی", 10762: "کودکان", 10765: "علمی‌تخیلی و فانتزی",
    10768: "جنگی و سیاسی",
}


def clean_title_and_year(raw_name: str) -> Tuple[str, Optional[int], str]:
    name = Path(raw_name).stem
    quality = " · ".join(dict.fromkeys([q.upper() for q in QUALITY_RE.findall(name)[:2]]))
    cleaned = re.sub(r"[._\[\]()-]+", " ", name)
    ym = YEAR_RE.search(cleaned)
    year = int(ym.group(1)) if ym else None
    if ym:
        cleaned = cleaned[: ym.start()]
    cleaned = NOISE_RE.sub("", QUALITY_RE.sub("", cleaned))
    cleaned = re.sub(r"\s{2,}", " ", cleaned).strip()
    return cleaned or name, year, quality


EP_PATTERNS = [
    # Standard: Foundation.S02E03.720p.WEB-DL.Farsi.Dubbed.Film2Media.mkv
    re.compile(r"^(?P<show>.+?)[._\s-]+S(?P<season>\d{1,2})[._\s-]*E(?P<ep>\d{1,3})\b", re.I),
    # 1x04 format
    re.compile(r"^(?P<show>.+?)[._\s-]+(?P<season>\d{1,2})x(?P<ep>\d{1,3})\b", re.I),
    # Folder-based fallback
    re.compile(r"S(?P<season>\d{1,2})[._\s-]*E(?P<ep>\d{1,3})\b", re.I),
    re.compile(r"(?:Season|فصل)[._\s-]*(?P<season>\d{1,2}).*?(?:Episode|Ep|قسمت)[._\s-]*(?P<ep>\d{1,3})", re.I),
]
SEASON_DIR_RE = re.compile(r"^(?:Season|S|فصل)[._\s-]*(?P<season>\d{1,2})$", re.I)


def detect_series_info(filename: str, dirpath: str = "", root_path: str = "") -> Tuple[str, str, Optional[int], Optional[int]]:
    stem = Path(filename).stem
    for pat in EP_PATTERNS:
        m = pat.search(stem)
        if m:
            season = int(m.group("season"))
            ep = int(m.group("ep"))
            raw_show = m.groupdict().get("show") or ""
            if not raw_show and dirpath:
                p = Path(dirpath)
                if SEASON_DIR_RE.match(p.name) and str(p.parent) != root_path:
                    raw_show = p.parent.name
                elif str(p) != root_path:
                    raw_show = p.name
            show = re.sub(r"[._\[\]()-]+", " ", raw_show)
            # Strip trailing year or noise from series name ONLY
            show = YEAR_RE.sub("", show)
            show = NOISE_RE.sub("", QUALITY_RE.sub("", show))
            show = re.sub(r"\s{2,}", " ", show).strip() or "سریال ناشناخته"
            return "series", show, season, ep
    return "movie", "", None, None


def _save_poster_from_path(bp: str, cache_name: str) -> Optional[str]:
    if not bp or not bp.startswith("/"):
        return None
    img_url = f"https://image.tmdb.org/t/p/w780{bp}"
    try:
        with requests.get(img_url, timeout=15, stream=True) as ir:
            if ir.status_code == 200:
                chunks, total = [], 0
                for c in ir.iter_content(32768):
                    total += len(c)
                    if total <= MAX_POSTER_BYTES:
                        chunks.append(c)
                if 0 < total <= MAX_POSTER_BYTES:
                    local_img = POSTER_DIR / cache_name
                    local_img.write_bytes(b"".join(chunks))
                    return str(local_img)
    except Exception:
        return None
    return None


def scan_all_pc_sources() -> Dict[str, int]:
    """
    Scans enabled PC folders and automatically removes deleted or renamed files
    ONLY for sources whose root directory is currently mounted/accessible!
    """
    conn = get_conn()
    sources = conn.execute("SELECT * FROM sources WHERE source_type='pc' AND enabled=1").fetchall()
    added_movies = 0
    updated_movies = 0
    deleted_movies = 0
    found_subs = 0
    deleted_subs = 0

    for src in sources:
        root_path = src["path"]
        # Do NOT purge if external HDD is temporarily unplugged / missing!
        if not os.path.isdir(root_path):
            continue

        seen_movie_paths = set()
        seen_sub_paths = set()

        for dirpath, _, filenames in os.walk(root_path, followlinks=False):
            videos = [f for f in filenames if Path(f).suffix.lower() in VIDEO_EXTS]
            subs = [f for f in filenames if Path(f).suffix.lower() in SUB_EXTS]
            local_poster = next((f for f in filenames if f.lower() in POSTER_NAMES), None)

            for vf in videos:
                full_video = os.path.join(dirpath, vf)
                seen_movie_paths.add(full_video)
                try:
                    fsize = os.path.getsize(full_video)
                except OSError:
                    fsize = 0

                parse_src = os.path.basename(dirpath) if (dirpath != root_path and len(videos) == 1) else vf
                clean_title, year, quality = clean_title_and_year(parse_src)
                m_type, s_name, s_num, e_num = detect_series_info(vf, dirpath, root_path)

                existing = conn.execute("SELECT id, media_type, series_name, season_number, episode_number, file_size FROM movies WHERE file_path=?", (full_video,)).fetchone()
                if existing:
                    movie_id = existing["id"]
                    if existing["file_size"] != fsize:
                        conn.execute("UPDATE movies SET file_size=? WHERE id=?", (fsize, movie_id))
                        updated_movies += 1
                    # Auto-fill series info if it was previously missed
                    if existing["media_type"] != m_type and m_type == "series" and not existing["series_name"]:
                        conn.execute(
                            "UPDATE movies SET media_type='series', series_name=?, season_number=?, episode_number=? WHERE id=?",
                            (s_name, s_num, e_num, movie_id),
                        )
                        updated_movies += 1
                else:
                    ext_label = Path(vf).suffix.lstrip(".").upper()
                    display_title = f"{s_name} - S{s_num:02d}E{e_num:02d}" if (m_type == "series" and s_num is not None and e_num is not None) else clean_title
                    cur = conn.execute(
                        "INSERT INTO movies (source_id, title, original_title, year, quality, folder_path, video_file, file_path, file_size, poster_file, media_type, series_name, season_number, episode_number) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        (src["id"], display_title, s_name if m_type == "series" else clean_title, year, f"{quality} {ext_label}".strip(), dirpath, vf, full_video, fsize, os.path.join(dirpath, local_poster) if local_poster else None, m_type, s_name, s_num, e_num),
                    )
                    movie_id = cur.lastrowid
                    added_movies += 1

                has_fa = False
                for sf in subs:
                    full_sub = os.path.join(dirpath, sf)
                    seen_sub_paths.add((movie_id, full_sub))
                    ex_sub = conn.execute("SELECT id, language FROM subtitles WHERE movie_id=? AND file_path=?", (movie_id, full_sub)).fetchone()
                    if ex_sub:
                        if ex_sub["language"] == "fa":
                            has_fa = True
                        continue
                    enc, lang = detect_encoding_and_language(full_sub)
                    conn.execute("INSERT INTO subtitles (movie_id, file_path, file_name, language, encoding, source) VALUES (?, ?, ?, ?, ?, 'local')", (movie_id, full_sub, sf, lang, enc))
                    found_subs += 1
                    if lang == "fa":
                        has_fa = True
                if not has_fa:
                    has_fa = bool(conn.execute("SELECT 1 FROM subtitles WHERE movie_id=? AND language='fa' LIMIT 1", (movie_id,)).fetchone())
                conn.execute("UPDATE movies SET has_persian_sub=? WHERE id=?", (1 if has_fa else 0, movie_id))

        # PURGE deleted or renamed movies belonging to this accessible source!
        existing_rows = conn.execute("SELECT id, file_path FROM movies WHERE source_id=?", (src["id"],)).fetchall()
        for r in existing_rows:
            fp = r["file_path"]
            if fp not in seen_movie_paths and not os.path.exists(fp):
                conn.execute("DELETE FROM movies WHERE id=?", (r["id"],))
                deleted_movies += 1

        # PURGE missing local subtitles
        local_subs = conn.execute(
            "SELECT s.id, s.file_path FROM subtitles s JOIN movies m ON m.id=s.movie_id WHERE m.source_id=? AND s.source='local'",
            (src["id"],),
        ).fetchall()
        for sr in local_subs:
            if not os.path.exists(sr["file_path"]):
                conn.execute("DELETE FROM subtitles WHERE id=?", (sr["id"],))
                deleted_subs += 1

        # Recompute has_persian_sub accurately after subtitle cleanup
        conn.execute(
            """
            UPDATE movies SET has_persian_sub = CASE
                WHEN EXISTS (SELECT 1 FROM subtitles s WHERE s.movie_id = movies.id AND s.language = 'fa') THEN 1
                ELSE 0
            END
            WHERE source_id=?
            """,
            (src["id"],),
        )

    conn.commit()
    conn.close()
    return {
        "added_movies": added_movies,
        "updated_movies": updated_movies,
        "deleted_movies": deleted_movies,
        "found_subtitles": found_subs,
        "deleted_subtitles": deleted_subs,
    }


def _fetch_tmdb_tv_show(show_name: str, api_key: str) -> Optional[Dict[str, Any]]:
    params: Dict[str, Any] = {"api_key": api_key, "query": show_name[:120], "language": "fa-IR"}
    r = requests.get("https://api.themoviedb.org/3/search/tv", params=params, timeout=12)
    r.raise_for_status()
    results = r.json().get("results") or []
    if not results:
        params["language"] = "en-US"
        r = requests.get("https://api.themoviedb.org/3/search/tv", params=params, timeout=12)
        r.raise_for_status()
        results = r.json().get("results") or []
    if not results:
        return None
    hit = results[0]
    tv_id = str(int(hit["id"]))
    details = requests.get(f"https://api.themoviedb.org/3/tv/{tv_id}", params={"api_key": api_key, "language": "fa-IR"}, timeout=12).json()
    if not details.get("overview"):
        details_en = requests.get(f"https://api.themoviedb.org/3/tv/{tv_id}", params={"api_key": api_key, "language": "en-US"}, timeout=12).json()
        details["overview"] = details_en.get("overview", "")
    gids = [g["id"] for g in details.get("genres", [])] if details.get("genres") else hit.get("genre_ids", [])
    genres_fa = ", ".join(dict.fromkeys(TMDB_GENRE_FA[g] for g in gids if g in TMDB_GENRE_FA))
    first_air = hit.get("first_air_date") or details.get("first_air_date") or ""
    year = int(first_air[:4]) if len(first_air) >= 4 else None
    rating = f"{hit.get('vote_average', 0):.1f}" if hit.get("vote_average") else ""
    bp = hit.get("backdrop_path") or hit.get("poster_path")
    slug = re.sub(r"[^a-zA-Z0-9]+", "_", show_name.lower()).strip("_")[:48] or tv_id
    poster_file = _save_poster_from_path(bp, f"series_{slug}.jpg") if bp else None
    return {
        "tmdb_id": tv_id,
        "name_fa": hit.get("name") or details.get("name") or show_name,
        "original_name": hit.get("original_name") or details.get("original_name") or show_name,
        "year": year,
        "rating": rating,
        "genres": genres_fa,
        "overview": details.get("overview") or hit.get("overview") or "",
        "poster_file": poster_file,
    }


def _fetch_tmdb_episode_info(tv_id: str, season: int, episode: int, api_key: str) -> Dict[str, str]:
    try:
        r = requests.get(
            f"https://api.themoviedb.org/3/tv/{tv_id}/season/{season}/episode/{episode}",
            params={"api_key": api_key, "language": "fa-IR"},
            timeout=10,
        )
        if r.status_code == 200:
            d = r.json()
            name = d.get("name") or ""
            overview = d.get("overview") or ""
            if not name or not overview:
                r_en = requests.get(
                    f"https://api.themoviedb.org/3/tv/{tv_id}/season/{season}/episode/{episode}",
                    params={"api_key": api_key, "language": "en-US"},
                    timeout=10,
                )
                if r_en.status_code == 200:
                    de = r_en.json()
                    name = name or de.get("name") or ""
                    overview = overview or de.get("overview") or ""
            runtime = d.get("runtime")
            return {"name": name, "overview": overview, "duration": f"{runtime} دقیقه" if runtime else ""}
    except Exception:
        pass
    return {"name": "", "overview": "", "duration": ""}


def fetch_tmdb_metadata_for_movie(movie_id: int) -> Dict[str, Any]:
    settings = get_settings()
    api_key = settings.get("tmdb_api_key", "").strip()
    if not api_key:
        raise ValueError("کلید TMDb API وارد نشده است.")
    conn = get_conn()
    movie = conn.execute("SELECT * FROM movies WHERE id=?", (movie_id,)).fetchone()
    if not movie:
        conn.close()
        raise ValueError("موردی با این شناسه پیدا نشد.")

    # Route TV series episodes to TMDb TV endpoints!
    if movie["media_type"] == "series" and movie["series_name"]:
        conn.close()
        return fetch_tmdb_metadata_for_series(movie["series_name"])

    query = (movie["original_title"] or movie["title"])[:120]
    params: Dict[str, Any] = {"api_key": api_key, "query": query, "language": "fa-IR"}
    if movie["year"]:
        params["year"] = int(movie["year"])
    resp = requests.get("https://api.themoviedb.org/3/search/movie", params=params, timeout=12)
    resp.raise_for_status()
    results = resp.json().get("results") or []
    if not results:
        params["language"] = "en-US"
        resp = requests.get("https://api.themoviedb.org/3/search/movie", params=params, timeout=12)
        resp.raise_for_status()
        results = resp.json().get("results") or []
    if not results:
        conn.close()
        return {"updated": False}

    hit = results[0]
    tmdb_id = str(int(hit["id"]))
    details = requests.get(f"https://api.themoviedb.org/3/movie/{tmdb_id}", params={"api_key": api_key, "language": "fa-IR"}, timeout=12).json()
    title_fa = hit.get("title") or movie["title"]
    orig_title = hit.get("original_title") or movie["original_title"]
    rel = hit.get("release_date") or ""
    year = int(rel[:4]) if len(rel) >= 4 else movie["year"]
    rating = f"{hit.get('vote_average', 0):.1f}" if hit.get("vote_average") else movie["rating"]
    overview = hit.get("overview") or details.get("overview") or movie["overview"]
    runtime = details.get("runtime")
    duration = f"{runtime // 60} ساعت و {runtime % 60} دقیقه" if runtime else movie["duration"]
    gids = [g["id"] for g in details.get("genres", [])] if details.get("genres") else hit.get("genre_ids", [])
    genres_fa = ", ".join(TMDB_GENRE_FA[g] for g in gids if g in TMDB_GENRE_FA)
    imdb_id = details.get("imdb_id") or movie["imdb_id"]

    bp = hit.get("backdrop_path") or hit.get("poster_path")
    poster_file = _save_poster_from_path(bp, f"movie_{movie_id}.jpg") if bp else movie["poster_file"]

    conn.execute(
        "UPDATE movies SET title=?, original_title=?, year=?, rating=?, duration=?, genres=?, overview=?, tmdb_id=?, imdb_id=?, poster_file=? WHERE id=?",
        (title_fa, orig_title, year, rating, duration, genres_fa, overview, tmdb_id, imdb_id, poster_file, movie_id),
    )
    conn.commit()
    conn.close()
    return {"updated": True, "title": title_fa, "year": year, "rating": rating}


def fetch_tmdb_metadata_for_series(series_name: str) -> Dict[str, Any]:
    """Updates ALL episodes of a TV series (PC or TV USB) using TMDb TV & Season APIs."""
    settings = get_settings()
    api_key = settings.get("tmdb_api_key", "").strip()
    if not api_key:
        raise ValueError("کلید TMDb API وارد نشده است.")

    show = _fetch_tmdb_tv_show(series_name, api_key)
    if not show:
        return {"updated": False, "series_name": series_name, "episodes_updated": 0}

    conn = get_conn()
    rows = conn.execute(
        "SELECT * FROM movies WHERE media_type='series' AND LOWER(series_name)=LOWER(?)",
        (series_name.strip(),),
    ).fetchall()

    updated = 0
    for row in rows:
        s_num = row["season_number"]
        e_num = row["episode_number"]
        ep_info = {"name": "", "overview": "", "duration": ""}
        if s_num is not None and e_num is not None:
            ep_info = _fetch_tmdb_episode_info(show["tmdb_id"], int(s_num), int(e_num), api_key)
        ep_title = ep_info["name"] or f"قسمت {e_num}" if e_num is not None else row["title"]
        full_title = f"{show['name_fa']} - S{int(s_num):02d}E{int(e_num):02d} · {ep_title}" if (s_num is not None and e_num is not None) else show["name_fa"]
        conn.execute(
            """
            UPDATE movies
            SET title=?, original_title=?, year=?, rating=?, duration=?, genres=?, overview=?, tmdb_id=?, poster_file=COALESCE(?, poster_file)
            WHERE id=?
            """,
            (
                full_title,
                show["original_name"],
                show["year"] or row["year"],
                show["rating"] or row["rating"],
                ep_info["duration"] or row["duration"],
                show["genres"] or row["genres"],
                ep_info["overview"] or show["overview"] or row["overview"],
                show["tmdb_id"],
                show["poster_file"],
                row["id"],
            ),
        )
        updated += 1

    conn.commit()
    conn.close()
    return {
        "updated": updated > 0,
        "series_name": show["name_fa"],
        "episodes_updated": updated,
        "rating": show["rating"],
    }
