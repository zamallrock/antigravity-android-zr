#!/usr/bin/env python3
"""Converts official Termux bootstrap-aarch64.zip into a length-preserving
com.agy.zr bootstrap.tar.gz without corrupting ELF binary offsets.
"""

import io
import os
import sys
import tarfile
import zipfile

OLD_PREFIX = b"/data/data/com.termux/files/usr"
NEW_PREFIX = b"/data/data/com.agy.zr/files/usr"
assert len(OLD_PREFIX) == len(NEW_PREFIX) == 31


def rewrite_bytes(data: bytes) -> bytes:
    if OLD_PREFIX in data:
        return data.replace(OLD_PREFIX, NEW_PREFIX)
    return data


def build_bootstrap(zip_path: str, out_tar_gz: str):
    os.makedirs(os.path.dirname(out_tar_gz), exist_ok=True)
    symlinks = []
    files_written = 0
    rewritten_count = 0

    with zipfile.ZipFile(zip_path, "r") as zf, tarfile.open(out_tar_gz, "w:gz", compresslevel=6) as tf:
        for info in zf.infolist():
            name = info.filename
            if name == "SYMLINKS.txt":
                raw = zf.read(info).decode("utf-8", errors="replace")
                for line in raw.splitlines():
                    if "\u2190" in line:
                        target, link_path = line.split("\u2190", 1)
                        target = target.replace(
                            "/data/data/com.termux/files/usr",
                            "/data/data/com.agy.zr/files/usr",
                        )
                        symlinks.append((link_path.strip(), target.strip()))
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
            if unix_mode == 0:
                unix_mode = 0o755 if (name.startswith("bin/") or name.startswith("libexec/")) else 0o644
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
