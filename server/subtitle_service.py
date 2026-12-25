import os
import re
import struct
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

import requests
from charset_normalizer import from_bytes

from db import SUB_CACHE_DIR
from security import sanitize_filename

PERSIAN_CHAR_RE = re.compile(r"[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF]")
OPENSUB_BASE = "https://api.opensubtitles.com/api/v1"
MAX_SUBTITLE_BYTES = 5 * 1024 * 1024  # 5 MB cap to prevent DoS


def compute_opensubtitles_hash(file_path: str) -> Optional[str]:
    try:
        longlongformat = "<q"
        bytesize = struct.calcsize(longlongformat)
        filesize = os.path.getsize(file_path)
        if filesize < 65536 * 2:
            return None
        filehash = filesize
        with open(file_path, "rb") as f:
            for _ in range(65536 // bytesize):
                buf = f.read(bytesize)
                (l_value,) = struct.unpack(longlongformat, buf)
                filehash = (filehash + l_value) & 0xFFFFFFFFFFFFFFFF
            f.seek(max(0, filesize - 65536), 0)
            for _ in range(65536 // bytesize):
                buf = f.read(bytesize)
                (l_value,) = struct.unpack(longlongformat, buf)
                filehash = (filehash + l_value) & 0xFFFFFFFFFFFFFFFF
        return f"{filehash:016x}"
    except Exception:
        return None


def detect_encoding_and_language(file_path: str) -> Tuple[str, str]:
    try:
        raw = Path(file_path).read_bytes()[:100_000]
    except Exception:
        return "utf-8", "unknown"
    best = from_bytes(raw).best()
    enc = (best.encoding if best else "utf-8") or "utf-8"
    text = str(best) if best else raw.decode("utf-8", errors="ignore")
    name_low = Path(file_path).name.lower()
    if any(tok in name_low for tok in (".fa.", ".per.", ".farsi.", "_fa", "persian")):
        return enc, "fa"
    if any(tok in name_low for tok in (".en.", ".eng.", "_en", "english")):
        return enc, "en"
    if len(PERSIAN_CHAR_RE.findall(text[:5000])) >= 15:
        return enc, "fa"
    return enc, "unknown"


def read_subtitle_as_utf8(file_path: str) -> str:
    raw = Path(file_path).read_bytes()[:MAX_SUBTITLE_BYTES]
    for candidate in ("utf-8-sig", "utf-8", "cp1256"):
        try:
            decoded = raw.decode(candidate)
            if candidate == "cp1256" and len(PERSIAN_CHAR_RE.findall(decoded[:4000])) < 5:
                continue
            return decoded
        except UnicodeDecodeError:
            continue
    best = from_bytes(raw).best()
    return str(best) if best else raw.decode("utf-8", errors="replace")


def search_persian_subtitles(
    query: str,
    year: Optional[int],
    imdb_id: Optional[str],
    video_path: Optional[str],
    api_key: str,
) -> List[Dict[str, Any]]:
    if not api_key:
        return []
    headers = {
        "Api-Key": api_key.strip(),
        "User-Agent": "CineLAN v1.1.0",
        "Accept": "application/json",
    }
    params: Dict[str, Any] = {"languages": "fa", "order_by": "download_count"}
    if video_path and os.path.exists(video_path):
        moviehash = compute_opensubtitles_hash(video_path)
        if moviehash:
            params["moviehash"] = moviehash
    if imdb_id:
        params["imdb_id"] = re.sub(r"\D", "", imdb_id)
    else:
        params["query"] = query[:120]
        if year:
            params["year"] = int(year)

    resp = requests.get(f"{OPENSUB_BASE}/subtitles", headers=headers, params=params, timeout=15)
    resp.raise_for_status()
    data = resp.json().get("data", [])

    results: List[Dict[str, Any]] = []
    for item in data[:12]:
        attrs = item.get("attributes", {})
        files = attrs.get("files") or []
        if not files:
            continue
        f0 = files[0]
        results.append({
            "file_id": f0.get("file_id"),
            "file_name": sanitize_filename(f0.get("file_name") or attrs.get("release") or "subtitle.srt"),
            "release": str(attrs.get("release", ""))[:180],
            "download_count": int(attrs.get("download_count", 0)),
            "moviehash_match": bool(attrs.get("moviehash_match", False)),
        })
    results.sort(key=lambda x: (x["moviehash_match"], x["download_count"]), reverse=True)
    return results


def download_and_save_persian_subtitle(
    file_id: int,
    target_folder: str,
    base_video_name: str,
    movie_id: int,
    api_key: str,
) -> Tuple[str, str]:
    headers = {
        "Api-Key": api_key.strip(),
        "User-Agent": "CineLAN v1.1.0",
        "Content-Type": "application/json",
        "Accept": "application/json",
    }
    dl_resp = requests.post(
        f"{OPENSUB_BASE}/download",
        headers=headers,
        json={"file_id": int(file_id)},
        timeout=15,
    )
    dl_resp.raise_for_status()
    link = str(dl_resp.json().get("link", ""))
    # Enforce strict HTTPS to prevent SSRF / cleartext downgrade
    if not link.startswith("https://"):
        raise RuntimeError("Rejected insecure subtitle download URL.")

    with requests.get(link, timeout=20, stream=True) as sub_resp:
        sub_resp.raise_for_status()
        chunks = []
        total = 0
        for chunk in sub_resp.iter_content(chunk_size=32768):
            total += len(chunk)
            if total > MAX_SUBTITLE_BYTES:
                raise RuntimeError("Subtitle file exceeds 5 MB safety limit.")
            chunks.append(chunk)
        raw_bytes = b"".join(chunks)

    try:
        text = raw_bytes.decode("utf-8-sig")
    except UnicodeDecodeError:
        try:
            text = raw_bytes.decode("cp1256")
        except UnicodeDecodeError:
            best = from_bytes(raw_bytes).best()
            text = str(best) if best else raw_bytes.decode("utf-8", errors="replace")

    stem = sanitize_filename(Path(base_video_name).stem, f"movie_{movie_id}")
    out_name = sanitize_filename(f"{stem}.fa.srt")
    if os.path.isdir(target_folder) and os.access(target_folder, os.W_OK):
        out_path = Path(target_folder) / out_name
    else:
        out_path = SUB_CACHE_DIR / f"movie_{movie_id}_{out_name}"

    out_path.write_text(text, encoding="utf-8-sig")
    return str(out_path), out_name
