import hmac
import ipaddress
import os
import re
import secrets
from pathlib import Path
from typing import Iterable, Optional

SAFE_FILENAME_RE = re.compile(r"[^A-Za-z0-9._\-\s\u0600-\u06FF]+")
FORBIDDEN_PREFIXES = (
    "/etc", "/proc", "/sys", "/dev", "/boot", "/root", "/sbin", "/usr/sbin",
    "c:\\windows", "c:\\program files", "c:\\program files (x86)", "c:\\programdata",
)


def generate_token() -> str:
    return secrets.token_urlsafe(32)


def constant_time_equals(a: Optional[str], b: Optional[str]) -> bool:
    if not a or not b:
        return False
    return hmac.compare_digest(a.encode("utf-8"), b.encode("utf-8"))


def mask_secret(val: str) -> str:
    if not val:
        return ""
    if len(val) <= 4:
        return "****"
    return "*" * (len(val) - 4) + val[-4:]


def sanitize_filename(name: str, fallback: str = "subtitle.fa.srt") -> str:
    base = os.path.basename(name or "").strip()
    cleaned = SAFE_FILENAME_RE.sub("_", base).strip(" .")
    return cleaned[:180] if cleaned else fallback


def is_private_or_loopback(host: str) -> bool:
    if not host:
        return False
    if host in ("127.0.0.1", "::1", "localhost"):
        return True
    try:
        ip = ipaddress.ip_address(host)
        return ip.is_loopback or ip.is_private
    except ValueError:
        return False


def is_forbidden_source_path(raw_path: str) -> bool:
    norm = str(Path(raw_path).resolve()).lower()
    return any(norm == p or norm.startswith(p + os.sep) or norm.startswith(p + "/") for p in FORBIDDEN_PREFIXES)


def is_path_within_roots(target_path: str, allowed_roots: Iterable[str]) -> bool:
    try:
        resolved = Path(target_path).resolve(strict=True)
    except OSError:
        return False
    for root in allowed_roots:
        try:
            root_resolved = Path(root).resolve(strict=True)
            if resolved.is_relative_to(root_resolved):
                return True
        except OSError:
            continue
    return False
