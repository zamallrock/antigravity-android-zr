#!/usr/bin/env python3
"""Converts official Termux bootstrap-aarch64.zip into a length-preserving
com.agy.zr bootstrap.tar.gz without corrupting ELF binary offsets.
"""

import io
import os
import posixpath
import sys
import tarfile
import zipfile

ALLOWED_ABS_LINK_PREFIXES = (
    "/data/data/com.agy.zr/files/usr/",
    "/data/user/0/com.agy.zr/files/usr/",
    "/system/",
)


def _validate_rel_path(path: str, label: str) -> str:
    if not path or "\x00" in path or path.startswith("/") or path.startswith("\\"):
        raise ValueError(f"Unsafe {label}: {path!r}")
    norm = path.replace("\\", "/")
    parts = [p for p in norm.split("/") if p]
    if any(p == ".." for p in parts):
        raise ValueError(f"Path traversal in {label}: {path!r}")
    return norm


def _validate_symlink_target(link_path: str, target: str) -> None:
    if not target or "\x00" in target:
        raise ValueError(f"Unsafe symlink target for {link_path!r}: {target!r}")
    if target.startswith("/"):
        norm = posixpath.normpath(target)
        if any(norm == p.rstrip("/") or norm.startswith(p) for p in ALLOWED_ABS_LINK_PREFIXES):
            return
        raise ValueError(f"Disallowed absolute symlink target: {link_path!r} -> {target!r}")
    base_dir = posixpath.dirname(link_path.rstrip("/"))
    resolved = posixpath.normpath(posixpath.join(base_dir, target))
    if resolved == ".." or resolved.startswith("../") or resolved.startswith("/"):
        raise ValueError(f"Symlink escapes bootstrap root: {link_path!r} -> {target!r}")

OLD_DATA = b"data/data/com.termux"
NEW_DATA = b"data/data/com.agy.zr"
OLD_USER = b"data/user/0/com.termux"
NEW_USER = b"data/user/0/com.agy.zr"
assert len(OLD_DATA) == len(NEW_DATA) == 20
assert len(OLD_USER) == len(NEW_USER) == 22


def rewrite_bytes(data: bytes) -> bytes:
    out = data
    if OLD_DATA in out:
        out = out.replace(OLD_DATA, NEW_DATA)
    if OLD_USER in out:
        out = out.replace(OLD_USER, NEW_USER)
    return out


def _extract_order_key(name: str):
    # Extract libraries and runtime config before bin/ so executables always have deps present.
    if name.startswith("lib/"):
        return (0, name)
    if name.startswith("etc/"):
        return (1, name)
    if name.startswith("libexec/"):
        return (2, name)
    if name.startswith("share/"):
        return (3, name)
    if name.startswith("bin/"):
        return (5, name)
    return (4, name)


def build_bootstrap(zip_path: str, out_tar_gz: str):
    parent = os.path.dirname(out_tar_gz)
    if parent:
        os.makedirs(parent, exist_ok=True)
    symlinks = []
    files_written = 0
    rewritten_count = 0

    with zipfile.ZipFile(zip_path, "r") as zf, tarfile.open(
        out_tar_gz, "w:gz", compresslevel=6, format=tarfile.GNU_FORMAT
    ) as tf:
        infos = sorted(zf.infolist(), key=lambda i: _extract_order_key(i.filename))
        for info in infos:
            name = _validate_rel_path(info.filename, "zip entry")
            if name == "SYMLINKS.txt":
                raw = zf.read(info).decode("utf-8", errors="replace")
                for line in raw.splitlines():
                    if "\u2190" in line:
                        target, link_path = line.split("\u2190", 1)
                        target = target.replace(
                            "data/data/com.termux",
                            "data/data/com.agy.zr",
                        ).replace(
                            "data/user/0/com.termux",
                            "data/user/0/com.agy.zr",
                        ).strip()
                        link_path = _validate_rel_path(link_path.strip(), "symlink path")
                        _validate_symlink_target(link_path, target)
                        symlinks.append((link_path, target))
                continue
            if info.is_dir():
                ti = tarfile.TarInfo(name=name.rstrip("/"))
                ti.type = tarfile.DIRTYPE
                ti.mode = 0o755
                tf.addfile(ti)
                continue

            raw = zf.read(info)
            patched = rewrite_bytes(raw)
            if patched is not raw:
                rewritten_count += 1

            ti = tarfile.TarInfo(name=name)
            ti.size = len(patched)
            unix_mode = (info.external_attr >> 16) & 0o777
            if name.startswith("bin/") or name.startswith("libexec/") or ".so" in os.path.basename(name):
                unix_mode = 0o755
            elif unix_mode == 0 or (unix_mode & 0o444) == 0:
                unix_mode = 0o644
            elif unix_mode in (0o600, 0o700):
                unix_mode = 0o755 if (unix_mode & 0o100) else 0o644
            ti.mode = unix_mode
            tf.addfile(ti, io.BytesIO(patched))
            files_written += 1

        for link_path, target in symlinks:
            ti = tarfile.TarInfo(name=link_path)
            ti.type = tarfile.SYMTYPE
            ti.linkname = target
            ti.mode = 0o777
            tf.addfile(ti)

    print(
        f"[bootstrap] wrote {out_tar_gz} ({os.path.getsize(out_tar_gz):,} B): "
        f"{files_written} files ({rewritten_count} rewritten to com.agy.zr), {len(symlinks)} symlinks"
    )


if __name__ == "__main__":
    if len(sys.argv) != 3:
        print(f"Usage: {sys.argv[0]} <bootstrap-aarch64.zip> <out-bootstrap.tar.gz>", file=sys.stderr)
        sys.exit(2)
    build_bootstrap(sys.argv[1], sys.argv[2])
