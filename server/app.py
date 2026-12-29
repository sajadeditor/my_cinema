import mimetypes
import os
import re
import socket
from pathlib import Path
from typing import Any, Dict, List, Optional

import uvicorn
from fastapi import Depends, FastAPI, Header, HTTPException, Query, Request
from fastapi.responses import FileResponse, HTMLResponse, PlainTextResponse, StreamingResponse
from pydantic import BaseModel, Field
from zeroconf import ServiceInfo, Zeroconf

from db import POSTER_DIR, SUB_CACHE_DIR, get_conn, get_settings, init_db, update_settings
from scanner import clean_title_and_year, detect_series_info, fetch_tmdb_metadata_for_movie, fetch_tmdb_metadata_for_series, scan_all_pc_sources
from security import (
    constant_time_equals,
    is_forbidden_source_path,
    is_path_within_roots,
    is_private_or_loopback,
    mask_secret,
)
from subtitle_service import (
    download_and_save_persian_subtitle,
    read_subtitle_as_utf8,
    search_persian_subtitles,
)

APP_VERSION = "5.0.0"
RANGE_RE = re.compile(r"^bytes=(\d*)-(\d*)$")

init_db()
app = FastAPI(title="My Movie Server", version=APP_VERSION)
# NO wildcard CORS: prevents arbitrary websites in the user's browser from hijacking the local server.

STATIC_INDEX = Path(__file__).resolve().parent / "static" / "index.html"
_zc: Optional[Zeroconf] = None
_svc_info: Optional[ServiceInfo] = None


def get_local_ip() -> str:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("8.8.8.8", 80))
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


def get_allowed_roots() -> List[str]:
    conn = get_conn()
    rows = conn.execute("SELECT path FROM sources WHERE source_type='pc' AND enabled=1").fetchall()
    conn.close()
    return [r["path"] for r in rows] + [str(POSTER_DIR), str(SUB_CACHE_DIR)]


def verify_lan_and_auth(
    request: Request,
    x_cinelan_token: Optional[str] = Header(default=None),
    token: Optional[str] = Query(default=None),
) -> None:
    client_host = request.client.host if request.client else ""
    if not is_private_or_loopback(client_host):
        raise HTTPException(403, "Access restricted to local home network.")
    # Localhost admin dashboard is allowed directly; LAN devices must present pairing token.
    if client_host in ("127.0.0.1", "::1"):
        return
    expected = get_settings().get("pairing_token", "")
    provided = x_cinelan_token or token
    if not constant_time_equals(provided, expected):
        raise HTTPException(401, "Invalid or missing pairing token.")


@app.middleware("http")
async def security_headers_middleware(request: Request, call_next):
    response = await call_next(request)
    response.headers["X-Content-Type-Options"] = "nosniff"
    response.headers["X-Frame-Options"] = "DENY"
    response.headers["Referrer-Policy"] = "no-referrer"
    if request.url.path.startswith("/api/"):
        response.headers["Cache-Control"] = "no-store"
    return response


@app.on_event("startup")
def startup_mdns() -> None:
    global _zc, _svc_info
    settings = get_settings()
    if settings.get("mdns_enabled") != "1":
        return
    try:
        ip = get_local_ip()
        port = int(settings.get("port", "8096"))
        name = settings.get("server_name", "PC-HOME")
        _zc = Zeroconf()
        _svc_info = ServiceInfo(
            "_cinelan._tcp.local.",
            f"{name}._cinelan._tcp.local.",
            addresses=[socket.inet_aton(ip)],
            port=port,
            properties={"name": name, "version": APP_VERSION},
        )
        _zc.register_service(_svc_info)
    except Exception as exc:
        print(f"[mDNS] Could not start Zeroconf: {exc}")


@app.on_event("shutdown")
def shutdown_mdns() -> None:
    global _zc, _svc_info
    if _zc and _svc_info:
        try:
            _zc.unregister_service(_svc_info)
            _zc.close()
        except Exception:
            pass


class SourceIn(BaseModel):
    name: str = Field(..., min_length=1, max_length=120)
    path: str = Field(..., min_length=1, max_length=400)
    source_type: str = Field(default="pc", pattern="^(pc|hdd)$")
    device_id: Optional[str] = Field(default=None, max_length=120)


class MoviePatch(BaseModel):
    media_type: Optional[str] = None
    series_name: Optional[str] = None
    season_number: Optional[int] = None
    episode_number: Optional[int] = None
    title: Optional[str] = Field(default=None, max_length=200)
    original_title: Optional[str] = Field(default=None, max_length=200)
    year: Optional[int] = Field(default=None, ge=1888, le=2100)
    rating: Optional[str] = Field(default=None, max_length=12)
    genres: Optional[str] = Field(default=None, max_length=240)
    custom_category: Optional[str] = Field(default=None, max_length=80)
    overview: Optional[str] = Field(default=None, max_length=2000)
    favorite: Optional[bool] = None
    watch_later: Optional[bool] = None
    watched: Optional[bool] = None
    progress: Optional[int] = Field(default=None, ge=0, le=100)
    collection_ids: Optional[List[int]] = None


class SubDownloadIn(BaseModel):
    file_id: int = Field(..., gt=0)


@app.get("/icon.png")
def serve_icon():
    return FileResponse(STATIC_DIR / "icon.png", media_type="image/png")


@app.get("/", response_class=HTMLResponse)
def serve_dashboard(request: Request):
    client_host = request.client.host if request.client else ""
    if client_host not in ("127.0.0.1", "::1"):
        raise HTTPException(403, "Admin dashboard is restricted to the host PC (localhost).")
    return STATIC_INDEX.read_text(encoding="utf-8")


@app.get("/api/status", dependencies=[Depends(verify_lan_and_auth)])
def api_status():
    conn = get_conn()
    movies_count = conn.execute("SELECT COUNT(*) FROM movies").fetchone()[0]
    missing_fa = conn.execute("SELECT COUNT(*) FROM movies WHERE has_persian_sub=0").fetchone()[0]
    subs_count = conn.execute("SELECT COUNT(*) FROM subtitles").fetchone()[0]
    conn.close()
    cache_bytes = sum(f.stat().st_size for f in POSTER_DIR.glob("*") if f.is_file())
    settings = get_settings()
    return {
        "version": APP_VERSION,
        "server_name": settings.get("server_name", "PC-HOME"),
        "ip": get_local_ip(),
        "port": int(settings.get("port", "8096")),
        "movies_count": movies_count,
        "missing_persian_sub_count": missing_fa,
        "subtitles_count": subs_count,
        "poster_cache_mb": round(cache_bytes / (1024 * 1024), 2),
    }



import secrets as _secrets
import time as _time

_PAIR_TTL_SECONDS = 300
_MAX_PENDING_PAIRS = 5
_pending_pairs: Dict[str, Dict[str, Any]] = {}


def _cleanup_pairs() -> None:
    now = _time.time()
    expired = [k for k, v in _pending_pairs.items() if now - v["created_at"] > _PAIR_TTL_SECONDS]
    for k in expired:
        _pending_pairs.pop(k, None)


class PairRequestIn(BaseModel):
    device_name: str = Field(default="Android TV", max_length=64)


@app.post("/api/pair/request")
def pair_request(payload: PairRequestIn, request: Request):
    client_host = request.client.host if request.client else ""
    if not is_private_or_loopback(client_host):
        raise HTTPException(403, "Pairing is restricted to local home network.")
    _cleanup_pairs()
    if len(_pending_pairs) >= _MAX_PENDING_PAIRS:
        oldest_key = min(_pending_pairs.keys(), key=lambda k: _pending_pairs[k]["created_at"])
        _pending_pairs.pop(oldest_key, None)
    request_id = _secrets.token_urlsafe(16)
    code = f"{_secrets.randbelow(900000) + 100000}"
    _pending_pairs[request_id] = {
        "request_id": request_id,
        "code": code,
        "device_name": payload.device_name.strip() or "Android TV",
        "client_ip": client_host,
        "status": "pending",
        "created_at": _time.time(),
    }
    return {"request_id": request_id, "code": code, "expires_in": _PAIR_TTL_SECONDS}


@app.get("/api/pair/pending")
def pair_pending(request: Request):
    client_host = request.client.host if request.client else ""
    if client_host not in ("127.0.0.1", "::1"):
        raise HTTPException(403, "Pending pairing requests are restricted to host PC.")
    _cleanup_pairs()
    items = [
        {
            "request_id": v["request_id"],
            "code": v["code"],
            "device_name": v["device_name"],
            "client_ip": v["client_ip"],
            "expires_in": max(0, int(_PAIR_TTL_SECONDS - (_time.time() - v["created_at"]))),
        }
        for v in _pending_pairs.values()
        if v["status"] == "pending"
    ]
    return {"requests": items}


@app.post("/api/pair/{request_id}/approve")
def pair_approve(request_id: str, request: Request):
    client_host = request.client.host if request.client else ""
    if client_host not in ("127.0.0.1", "::1"):
        raise HTTPException(403, "Only host PC can approve pairing.")
    _cleanup_pairs()
    item = _pending_pairs.get(request_id)
    if not item or item["status"] != "pending":
        raise HTTPException(404, "Pairing request expired or not found.")
    item["status"] = "approved"
    return {"ok": True}


@app.post("/api/pair/{request_id}/reject")
def pair_reject(request_id: str, request: Request):
    client_host = request.client.host if request.client else ""
    if client_host not in ("127.0.0.1", "::1"):
        raise HTTPException(403, "Only host PC can reject pairing.")
    _cleanup_pairs()
    item = _pending_pairs.get(request_id)
    if item:
        item["status"] = "rejected"
    return {"ok": True}


@app.get("/api/pair/status/{request_id}")
def pair_status(request_id: str, request: Request):
    client_host = request.client.host if request.client else ""
    if not is_private_or_loopback(client_host):
        raise HTTPException(403, "Restricted to local home network.")
    _cleanup_pairs()
    item = _pending_pairs.get(request_id)
    if not item:
        return {"status": "expired"}
    if item["status"] == "approved":
        token = get_settings().get("pairing_token", "")
        # Single-use delivery: remove immediately so token cannot be replayed
        _pending_pairs.pop(request_id, None)
        return {"status": "approved", "pairing_token": token}
    if item["status"] == "rejected":
        _pending_pairs.pop(request_id, None)
        return {"status": "rejected"}
    return {"status": "pending"}


@app.get("/api/pairing-token")
def get_pairing_token(request: Request):
    # Strictly host PC only — used to pair Android TV once.
    client_host = request.client.host if request.client else ""
    if client_host not in ("127.0.0.1", "::1"):
        raise HTTPException(403, "Pairing token can only be viewed on the host PC.")
    return {"pairing_token": get_settings().get("pairing_token", "")}


@app.get("/api/sources", dependencies=[Depends(verify_lan_and_auth)])
def list_sources():
    conn = get_conn()
    rows = conn.execute("SELECT * FROM sources ORDER BY id DESC").fetchall()
    conn.close()
    return [dict(r) for r in rows]


@app.post("/api/sources", dependencies=[Depends(verify_lan_and_auth)])
def add_source(payload: SourceIn):
    if payload.source_type == "pc" and is_forbidden_source_path(payload.path):
        raise HTTPException(400, "System directories cannot be added as media sources.")
    conn = get_conn()
    cur = conn.execute(
        "INSERT INTO sources (name, path, source_type, device_id) VALUES (?, ?, ?, ?)",
        (payload.name.strip(), payload.path.strip(), payload.source_type, payload.device_id),
    )
    conn.commit()
    row = conn.execute("SELECT * FROM sources WHERE id=?", (cur.lastrowid,)).fetchone()
    conn.close()
    return dict(row)


@app.delete("/api/sources/{source_id}", dependencies=[Depends(verify_lan_and_auth)])
def delete_source(source_id: int):
    conn = get_conn()
    conn.execute("DELETE FROM sources WHERE id=?", (source_id,))
    conn.commit()
    conn.close()
    return {"deleted": True}


@app.post("/api/scan", dependencies=[Depends(verify_lan_and_auth)])
def run_scan():
    return scan_all_pc_sources()


@app.get("/api/movies", dependencies=[Depends(verify_lan_and_auth)])
def list_movies(
    q: Optional[str] = Query(None, max_length=120),
    genre: Optional[str] = Query(None, max_length=60),
    source_type: Optional[str] = Query(None, pattern="^(pc|hdd|tv_usb)$"),
    missing_fa_sub: Optional[bool] = Query(None),
    favorite: Optional[bool] = Query(None),
    watch_later: Optional[bool] = Query(None),
    watched: Optional[bool] = Query(None),
    collection_id: Optional[int] = Query(None),
):
    conn = get_conn()
    sql = "SELECT m.*, s.name AS source_name, s.source_type AS source_type FROM movies m JOIN sources s ON s.id = m.source_id WHERE 1=1"
    params: List[Any] = []
    if q:
        sql += " AND (m.title LIKE ? OR m.original_title LIKE ? OR m.folder_path LIKE ?)"
        like = f"%{q}%"
        params.extend([like, like, like])
    if genre:
        sql += " AND m.genres LIKE ?"
        params.append(f"%{genre}%")
    if source_type:
        sql += " AND s.source_type = ?"
        params.append(source_type)
    if missing_fa_sub is True:
        sql += " AND m.has_persian_sub = 0"
    if favorite is True:
        sql += " AND m.favorite = 1"
    if watch_later is True:
        sql += " AND m.watch_later = 1"
    if watched is True:
        sql += " AND m.watched = 1"
    if collection_id is not None:
        sql += " AND m.id IN (SELECT movie_id FROM movie_collections WHERE collection_id=?)"
        params.append(collection_id)
    sql += " ORDER BY m.id DESC"
    rows = conn.execute(sql, params).fetchall()
    roots = get_allowed_roots()
    result = []
    for r in rows:
        d = dict(r)
        subs = conn.execute("SELECT id, file_name, language, encoding, source FROM subtitles WHERE movie_id=?", (r["id"],)).fetchall()
        cols = conn.execute("SELECT c.id, c.name FROM collections c JOIN movie_collections mc ON mc.collection_id = c.id WHERE mc.movie_id=?", (r["id"],)).fetchall()
        d["subtitles"] = [dict(s) for s in subs]
        d["collections"] = [dict(c) for c in cols]
        d["available"] = bool((r["source_type"] == "pc" and is_path_within_roots(r["file_path"], roots)) or r["source_type"] == "tv_usb")
        result.append(d)
    conn.close()
    return result


@app.patch("/api/movies/{movie_id}", dependencies=[Depends(verify_lan_and_auth)])
def patch_movie(movie_id: int, payload: MoviePatch):
    conn = get_conn()
    if not conn.execute("SELECT 1 FROM movies WHERE id=?", (movie_id,)).fetchone():
        conn.close()
        raise HTTPException(404, "Movie not found")
    fields, values = [], []
    for col in ("title", "original_title", "year", "rating", "genres", "overview", "progress", "media_type", "series_name", "season_number", "episode_number", "custom_category"):
        val = getattr(payload, col)
        if val is not None:
            fields.append(f"{col}=?")
            values.append(val)
    for bcol in ("favorite", "watch_later", "watched"):
        val = getattr(payload, bcol)
        if val is not None:
            fields.append(f"{bcol}=?")
            values.append(1 if val else 0)
    if fields:
        values.append(movie_id)
        conn.execute(f"UPDATE movies SET {', '.join(fields)} WHERE id=?", values)
    if payload.collection_ids is not None:
        conn.execute("DELETE FROM movie_collections WHERE movie_id=?", (movie_id,))
        for cid in payload.collection_ids:
            conn.execute("INSERT OR IGNORE INTO movie_collections (movie_id, collection_id) VALUES (?, ?)", (movie_id, cid))
    conn.commit()
    conn.close()
    return {"updated": True}


@app.post("/api/movies/{movie_id}/fetch-metadata", dependencies=[Depends(verify_lan_and_auth)])
def api_fetch_meta(movie_id: int):
    try:
        return fetch_tmdb_metadata_for_movie(movie_id)
    except Exception as exc:
        raise HTTPException(400, str(exc))


@app.post("/api/movies/{movie_id}/subtitles/search", dependencies=[Depends(verify_lan_and_auth)])
def api_search_subs(movie_id: int):
    settings = get_settings()
    api_key = settings.get("opensubtitles_api_key", "").strip()
    if not api_key:
        raise HTTPException(400, "کلید OpenSubtitles API وارد نشده است.")
    conn = get_conn()
    movie = conn.execute("SELECT * FROM movies WHERE id=?", (movie_id,)).fetchone()
    conn.close()
    if not movie:
        raise HTTPException(404, "Movie not found.")
    roots = get_allowed_roots()
    safe_vpath = movie["file_path"] if is_path_within_roots(movie["file_path"], roots) else None
    results = search_persian_subtitles(movie["original_title"] or movie["title"], movie["year"], movie["imdb_id"], safe_vpath, api_key)
    return {"results": results}


@app.post("/api/movies/{movie_id}/subtitles/download", dependencies=[Depends(verify_lan_and_auth)])
def api_download_sub(movie_id: int, payload: SubDownloadIn):
    settings = get_settings()
    api_key = settings.get("opensubtitles_api_key", "").strip()
    if not api_key:
        raise HTTPException(400, "کلید OpenSubtitles API وارد نشده است.")
    conn = get_conn()
    movie = conn.execute("SELECT * FROM movies WHERE id=?", (movie_id,)).fetchone()
    if not movie:
        conn.close()
        raise HTTPException(404, "Movie not found.")
    saved_path, saved_name = download_and_save_persian_subtitle(payload.file_id, movie["folder_path"], movie["video_file"], movie_id, api_key)
    conn.execute("INSERT INTO subtitles (movie_id, file_path, file_name, language, encoding, source) VALUES (?, ?, ?, 'fa', 'utf-8', 'opensubtitles')", (movie_id, saved_path, saved_name))
    conn.execute("UPDATE movies SET has_persian_sub=1 WHERE id=?", (movie_id,))
    conn.commit()
    conn.close()
    return {"downloaded": True, "file_name": saved_name}


@app.post("/api/subtitles/auto-download-missing", dependencies=[Depends(verify_lan_and_auth)])
def api_auto_download_missing():
    settings = get_settings()
    api_key = settings.get("opensubtitles_api_key", "").strip()
    if not api_key:
        raise HTTPException(400, "کلید OpenSubtitles API وارد نشده است.")
    conn = get_conn()
    missing = conn.execute("SELECT * FROM movies WHERE has_persian_sub=0").fetchall()
    conn.close()
    roots = get_allowed_roots()
    downloaded, failed = 0, 0
    for m in missing:
        try:
            safe_vpath = m["file_path"] if is_path_within_roots(m["file_path"], roots) else None
            hits = search_persian_subtitles(m["original_title"] or m["title"], m["year"], m["imdb_id"], safe_vpath, api_key)
            if not hits:
                continue
            saved_path, saved_name = download_and_save_persian_subtitle(hits[0]["file_id"], m["folder_path"], m["video_file"], m["id"], api_key)
            c2 = get_conn()
            c2.execute("INSERT INTO subtitles (movie_id, file_path, file_name, language, encoding, source) VALUES (?, ?, ?, 'fa', 'utf-8', 'opensubtitles')", (m["id"], saved_path, saved_name))
            c2.execute("UPDATE movies SET has_persian_sub=1 WHERE id=?", (m["id"],))
            c2.commit()
            c2.close()
            downloaded += 1
        except Exception:
            failed += 1
    return {"checked": len(missing), "downloaded": downloaded, "failed": failed}


@app.get("/stream/{movie_id}", dependencies=[Depends(verify_lan_and_auth)])
async def stream_video(movie_id: int, request: Request):
    conn = get_conn()
    movie = conn.execute("SELECT file_path FROM movies WHERE id=?", (movie_id,)).fetchone()
    conn.close()
    if not movie:
        raise HTTPException(404, "Movie not found.")
    file_path = movie["file_path"]
    # Strict path traversal guard: never serve outside registered media roots!
    if not is_path_within_roots(file_path, get_allowed_roots()):
        raise HTTPException(403, "Access to this path is blocked.")
    file_size = os.path.getsize(file_path)
    mime_type = mimetypes.guess_type(file_path)[0] or "video/x-matroska"
    range_header = request.headers.get("range")
    if range_header:
        m = RANGE_RE.match(range_header.strip())
        if not m:
            raise HTTPException(416, "Malformed Range header.")
        start = int(m.group(1)) if m.group(1) else 0
        end = int(m.group(2)) if m.group(2) else file_size - 1
        if start < 0 or start >= file_size or end < start:
            raise HTTPException(416, "Requested range not satisfiable.")
        end = min(end, file_size - 1)
        length = end - start + 1

        def iter_range():
            with open(file_path, "rb") as f:
                f.seek(start)
                rem = length
                while rem > 0:
                    chunk = f.read(min(1024 * 512, rem))
                    if not chunk:
                        break
                    rem -= len(chunk)
                    yield chunk

        return StreamingResponse(
            iter_range(), status_code=206, media_type=mime_type,
            headers={"Content-Range": f"bytes {start}-{end}/{file_size}", "Accept-Ranges": "bytes", "Content-Length": str(length)},
        )
    return FileResponse(file_path, media_type=mime_type)


@app.get("/subtitle/{subtitle_id}", response_class=PlainTextResponse, dependencies=[Depends(verify_lan_and_auth)])
def serve_subtitle(subtitle_id: int):
    conn = get_conn()
    sub = conn.execute("SELECT * FROM subtitles WHERE id=?", (subtitle_id,)).fetchone()
    conn.close()
    if not sub or not is_path_within_roots(sub["file_path"], get_allowed_roots()):
        raise HTTPException(404, "Subtitle file not available.")
    if get_settings().get("auto_sub_encoding", "1") == "1":
        return PlainTextResponse(read_subtitle_as_utf8(sub["file_path"]), media_type="text/plain; charset=utf-8")
    return FileResponse(sub["file_path"], media_type="text/plain")



@app.get("/subtitle/{subtitle_id}.vtt", response_class=PlainTextResponse, dependencies=[Depends(verify_lan_and_auth)])
def serve_subtitle_vtt(subtitle_id: int):
    conn = get_conn()
    sub = conn.execute("SELECT * FROM subtitles WHERE id=?", (subtitle_id,)).fetchone()
    conn.close()
    if not sub:
        raise HTTPException(404, "Subtitle not found")
    p = Path(sub["file_path"])
    if not p.is_file():
        raise HTTPException(404, "Subtitle file missing")
    raw = p.read_bytes()
    text = None
    for enc in ("utf-8-sig", "utf-8", "cp1256", "latin-1"):
        try:
            text = raw.decode(enc)
            break
        except Exception:
            continue
    if text is None:
        text = raw.decode("utf-8", errors="ignore")
    if not text.lstrip().startswith("WEBVTT"):
        text = "WEBVTT\n\n" + re.sub(r"(\d{2}:\d{2}:\d{2}),(\d{3})", r"\1.\2", text)
    return PlainTextResponse(text, media_type="text/vtt; charset=utf-8")


@app.post("/api/server/shutdown")
def shutdown_server(request: Request):
    client_host = request.client.host if request.client else ""
    if client_host not in ("127.0.0.1", "::1"):
        raise HTTPException(403, "Shutdown is restricted to host PC.")
    import threading, time
    def _bye():
        time.sleep(0.4)
        os._exit(0)
    threading.Thread(target=_bye, daemon=True).start()
    return {"ok": True}


@app.get("/poster/{movie_id}", dependencies=[Depends(verify_lan_and_auth)])
def serve_poster(movie_id: int):
    conn = get_conn()
    m = conn.execute("SELECT poster_file FROM movies WHERE id=?", (movie_id,)).fetchone()
    conn.close()
    if not m or not m["poster_file"] or not is_path_within_roots(m["poster_file"], get_allowed_roots()):
        raise HTTPException(404, "Poster not found.")
    return FileResponse(m["poster_file"])



class CollectionIn(BaseModel):
    name: str = Field(..., min_length=1, max_length=80)


@app.get("/api/collections", dependencies=[Depends(verify_lan_and_auth)])
def list_collections():
    conn = get_conn()
    rows = conn.execute(
        """
        SELECT c.id, c.name, COUNT(mc.movie_id) AS movie_count
        FROM collections c
        LEFT JOIN movie_collections mc ON mc.collection_id = c.id
        GROUP BY c.id
        ORDER BY c.id DESC
        """
    ).fetchall()
    conn.close()
    return [dict(r) for r in rows]


@app.post("/api/collections", dependencies=[Depends(verify_lan_and_auth)])
def create_collection(payload: CollectionIn):
    name = payload.name.strip()
    conn = get_conn()
    try:
        cur = conn.execute("INSERT INTO collections (name) VALUES (?)", (name,))
        conn.commit()
        row = conn.execute("SELECT id, name FROM collections WHERE id=?", (cur.lastrowid,)).fetchone()
        res = dict(row)
        res["movie_count"] = 0
        return res
    except Exception:
        row = conn.execute("SELECT id, name FROM collections WHERE name=?", (name,)).fetchone()
        if row:
            return dict(row)
        raise HTTPException(400, "Could not create collection.")
    finally:
        conn.close()


@app.delete("/api/collections/{collection_id}", dependencies=[Depends(verify_lan_and_auth)])
def delete_collection(collection_id: int):
    conn = get_conn()
    conn.execute("DELETE FROM collections WHERE id=?", (collection_id,))
    conn.commit()
    conn.close()
    return {"ok": True}


@app.post("/api/movies/{movie_id}/collections/{collection_id}", dependencies=[Depends(verify_lan_and_auth)])
def add_movie_to_collection(movie_id: int, collection_id: int):
    conn = get_conn()
    conn.execute(
        "INSERT OR IGNORE INTO movie_collections (movie_id, collection_id) VALUES (?, ?)",
        (movie_id, collection_id),
    )
    conn.commit()
    conn.close()
    return {"ok": True}


@app.delete("/api/movies/{movie_id}/collections/{collection_id}", dependencies=[Depends(verify_lan_and_auth)])
def remove_movie_from_collection(movie_id: int, collection_id: int):
    conn = get_conn()
    conn.execute(
        "DELETE FROM movie_collections WHERE movie_id=? AND collection_id=?",
        (movie_id, collection_id),
    )
    conn.commit()
    conn.close()
    return {"ok": True}


@app.post("/api/movies/fetch-all-metadata", dependencies=[Depends(verify_lan_and_auth)])
def api_fetch_all_metadata():
    conn = get_conn()
    rows = conn.execute("SELECT id FROM movies ORDER BY id DESC").fetchall()
    conn.close()
    updated = 0
    for r in rows:
        try:
            res = fetch_tmdb_metadata_for_movie(r["id"])
            if res:
                updated += 1
        except Exception:
            continue
    return {"checked": len(rows), "updated": updated}


@app.get("/api/settings", dependencies=[Depends(verify_lan_and_auth)])
def api_get_settings():
    s = get_settings()
    # NEVER leak plaintext API keys or pairing token over /api/settings!
    return {
        "server_name": s.get("server_name", "PC-HOME"),
        "port": s.get("port", "8096"),
        "auto_sub_encoding": s.get("auto_sub_encoding", "1"),
        "auto_download_persian_sub": s.get("auto_download_persian_sub", "1"),
        "mdns_enabled": s.get("mdns_enabled", "1"),
        "default_player": s.get("default_player", "potplayer"),
        "hero_date_offset": s.get("hero_date_offset", "0"),
        "tmdb_api_key_masked": mask_secret(s.get("tmdb_api_key", "")),
        "tmdb_configured": bool(s.get("tmdb_api_key", "")),
        "opensubtitles_api_key_masked": mask_secret(s.get("opensubtitles_api_key", "")),
        "opensubtitles_configured": bool(s.get("opensubtitles_api_key", "")),
    }


@app.post("/api/settings", dependencies=[Depends(verify_lan_and_auth)])
def api_save_settings(payload: Dict[str, Any]):
    update_settings(payload)
    return api_get_settings()



def _open_studio_window(url: str) -> None:
    import shutil, subprocess, threading, time, webbrowser
    def _runner():
        time.sleep(1.2)
        if os.name == "nt":
            candidates = [
                shutil.which("msedge"),
                shutil.which("chrome"),
                r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
                r"C:\Program Files\Google\Chrome\Application\chrome.exe",
            ]
            for exe in candidates:
                if exe and os.path.exists(exe):
                    try:
                        subprocess.Popen([exe, f"--app={url}", "--window-size=1280,820"])
                        return
                    except Exception:
                        pass
        try:
            webbrowser.open(url)
        except Exception:
            pass
    threading.Thread(target=_runner, daemon=True).start()




# ---------------- My Movie v5.0.0 Endpoints ----------------

def _detect_installed_players() -> Dict[str, Dict[str, Any]]:
    import shutil
    players: Dict[str, Dict[str, Any]] = {
        "potplayer": {"name": "PotPlayer", "exe": None, "installed": False},
        "kmplayer": {"name": "KMPlayer", "exe": None, "installed": False},
        "vlc": {"name": "VLC Player", "exe": None, "installed": False},
        "system": {"name": "پخش‌کننده پیش‌فرض ویندوز", "exe": "system", "installed": True},
        "browser": {"name": "پخش داخلی مرورگر", "exe": "browser", "installed": True},
    }
    if os.name == "nt":
        candidates = {
            "potplayer": [
                shutil.which("PotPlayerMini64.exe"),
                shutil.which("PotPlayerMini.exe"),
                r"C:\Program Files\DAUM\PotPlayer\PotPlayerMini64.exe",
                r"C:\Program Files (x86)\DAUM\PotPlayer\PotPlayerMini.exe",
            ],
            "kmplayer": [
                shutil.which("KMPlayer64.exe"),
                shutil.which("KMPlayer.exe"),
                r"C:\Program Files\KMPlayer 64X\KMPlayer64.exe",
                r"C:\KMPlayer\KMPlayer.exe",
                r"C:\Program Files (x86)\The KMPlayer\KMPlayer.exe",
            ],
            "vlc": [
                shutil.which("vlc.exe"),
                r"C:\Program Files\VideoLAN\VLC\vlc.exe",
                r"C:\Program Files (x86)\VideoLAN\VLC\vlc.exe",
            ],
        }
        for key, paths in candidates.items():
            for path in paths:
                if path and os.path.isfile(path):
                    players[key]["exe"] = path
                    players[key]["installed"] = True
                    break
    else:
        for key, bin_name in (("vlc", "vlc"), ("potplayer", "potplayer"), ("kmplayer", "kmplayer")):
            found = shutil.which(bin_name)
            if found:
                players[key]["exe"] = found
                players[key]["installed"] = True
    return players


@app.get("/api/players/detect")
def api_detect_players(request: Request):
    client_host = request.client.host if request.client else ""
    if client_host not in ("127.0.0.1", "::1"):
        raise HTTPException(403, "Player detection is restricted to host PC.")
    return {"players": _detect_installed_players(), "default_player": get_settings().get("default_player", "potplayer")}


class NativePlayIn(BaseModel):
    player: Optional[str] = Field(default=None, max_length=32)


@app.post("/api/movies/{movie_id}/play-native")
def api_play_native(movie_id: int, payload: NativePlayIn, request: Request):
    import subprocess
    client_host = request.client.host if request.client else ""
    if client_host not in ("127.0.0.1", "::1"):
        raise HTTPException(403, "Launching native PC players is restricted to host PC.")
    conn = get_conn()
    movie = conn.execute("SELECT file_path FROM movies WHERE id=?", (movie_id,)).fetchone()
    conn.close()
    if not movie:
        raise HTTPException(404, "Movie not found.")
    file_path = movie["file_path"]
    if not is_path_within_roots(file_path, get_allowed_roots()):
        raise HTTPException(403, "Access to this path is blocked.")
    if not os.path.isfile(file_path):
        raise HTTPException(404, "فایل روی هارد پیدا نشد. لطفاً اسکن مجدد انجام دهید.")

    choice = (payload.player or get_settings().get("default_player", "potplayer")).lower()
    detected = _detect_installed_players()
    exe = detected.get(choice, {}).get("exe")

    if choice == "system" or not exe or exe == "browser":
        if os.name == "nt":
            os.startfile(file_path)  # noqa: S606
            return {"launched": True, "player": "system"}
        raise HTTPException(400, "پخش‌کننده انتخاب‌شده نصب نیست. می‌توانید پخش داخلی مرورگر را انتخاب کنید.")

    subprocess.Popen([exe, file_path], shell=False)
    return {"launched": True, "player": choice, "exe": exe}


class SeriesMetaIn(BaseModel):
    series_name: str = Field(..., min_length=1, max_length=160)


@app.post("/api/series/fetch-metadata", dependencies=[Depends(verify_lan_and_auth)])
def api_fetch_series_meta(payload: SeriesMetaIn):
    try:
        return fetch_tmdb_metadata_for_series(payload.series_name.strip())
    except Exception as exc:
        raise HTTPException(400, str(exc))


@app.post("/api/series/fetch-all-metadata", dependencies=[Depends(verify_lan_and_auth)])
def api_fetch_all_series_meta():
    conn = get_conn()
    rows = conn.execute(
        "SELECT DISTINCT series_name FROM movies WHERE media_type='series' AND TRIM(series_name) != ''"
    ).fetchall()
    conn.close()
    updated_shows = 0
    updated_eps = 0
    for r in rows:
        try:
            res = fetch_tmdb_metadata_for_series(r["series_name"])
            if res.get("updated"):
                updated_shows += 1
                updated_eps += int(res.get("episodes_updated", 0))
        except Exception:
            continue
    return {"series_checked": len(rows), "series_updated": updated_shows, "episodes_updated": updated_eps}


class TvUsbFileIn(BaseModel):
    file_name: str = Field(..., min_length=1, max_length=300)
    uri: str = Field(..., min_length=1, max_length=800)
    folder_name: str = Field(default="USB TV", max_length=160)
    file_size: int = Field(default=0, ge=0)


class TvUsbSyncIn(BaseModel):
    device_id: str = Field(default="android-tv-usb", min_length=1, max_length=100)
    device_name: str = Field(default="هارد اکسترنال TV", min_length=1, max_length=100)
    files: List[TvUsbFileIn] = Field(default_factory=list)


@app.post("/api/tv_usb/sync", dependencies=[Depends(verify_lan_and_auth)])
def api_tv_usb_sync(payload: TvUsbSyncIn):
    """
    Syncs TV-attached USB HDD files with the PC server database so TV USB movies & series
    get FULL feature parity: smart series detection, TMDb metadata, genres, custom categories,
    collections, and automatic cleanup of deleted/renamed USB files!
    """
    src_path = f"tvusb://{payload.device_id}"
    conn = get_conn()
    src = conn.execute("SELECT id FROM sources WHERE path=?", (src_path,)).fetchone()
    if src:
        source_id = src["id"]
        conn.execute("UPDATE sources SET name=?, last_seen=CURRENT_TIMESTAMP WHERE id=?", (payload.device_name, source_id))
    else:
        cur = conn.execute(
            "INSERT INTO sources (name, path, source_type, device_id, last_seen) VALUES (?, ?, 'tv_usb', ?, CURRENT_TIMESTAMP)",
            (payload.device_name, src_path, payload.device_id),
        )
        source_id = cur.lastrowid

    seen_uris = set()
    added = 0
    for f in payload.files[:500]:
        seen_uris.add(f.uri)
        existing = conn.execute("SELECT id FROM movies WHERE file_path=?", (f.uri,)).fetchone()
        if existing:
            continue
        clean_title, year, quality = clean_title_and_year(f.file_name)
        m_type, s_name, s_num, e_num = detect_series_info(f.file_name, f.folder_name, "")
        display_title = f"{s_name} - S{s_num:02d}E{e_num:02d}" if (m_type == "series" and s_num is not None and e_num is not None) else clean_title
        conn.execute(
            """
            INSERT INTO movies
            (source_id, title, original_title, year, quality, folder_path, video_file, file_path, file_size, media_type, series_name, season_number, episode_number)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                source_id,
                display_title,
                s_name if m_type == "series" else clean_title,
                year,
                quality or Path(f.file_name).suffix.lstrip(".").upper() or "USB",
                f.folder_name,
                f.file_name,
                f.uri,
                f.file_size,
                m_type,
                s_name,
                s_num,
                e_num,
            ),
        )
        added += 1

    # Purge deleted/renamed files from this TV USB device
    deleted = 0
    if seen_uris:
        for r in conn.execute("SELECT id, file_path FROM movies WHERE source_id=?", (source_id,)).fetchall():
            if r["file_path"] not in seen_uris:
                conn.execute("DELETE FROM movies WHERE id=?", (r["id"],))
                deleted += 1

    conn.commit()
    rows = conn.execute(
        "SELECT m.*, s.name AS source_name, s.source_type AS source_type FROM movies m JOIN sources s ON s.id = m.source_id WHERE m.source_id=? ORDER BY m.id DESC",
        (source_id,),
    ).fetchall()
    result = []
    for r in rows:
        d = dict(r)
        cols = conn.execute("SELECT c.id, c.name FROM collections c JOIN movie_collections mc ON mc.collection_id = c.id WHERE mc.movie_id=?", (r["id"],)).fetchall()
        d["subtitles"] = []
        d["collections"] = [dict(c) for c in cols]
        d["available"] = True
        result.append(d)
    conn.close()
    return {"added": added, "deleted": deleted, "items": result}


if __name__ == "__main__":

    import sys
    if sys.stdout is None:
        sys.stdout = open(os.devnull, "w")
    if sys.stderr is None:
        sys.stderr = open(os.devnull, "w")

    settings = get_settings()
    port = int(settings.get("port", "8096"))
    print(f"My Movie Server v{APP_VERSION} running at http://{get_local_ip()}:{port}")
    print(f"Admin Dashboard (Host PC only): http://127.0.0.1:{port}")
    if os.environ.get("MYMOVIE_NO_BROWSER") != "1":
        _open_studio_window(f"http://127.0.0.1:{port}")
    uvicorn.run(app, host="0.0.0.0", port=port)
