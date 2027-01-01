#!/usr/bin/env python3
"""AOT binary patcher for running official Linux ARM64 language_server on Android.

Resolves function bounds dynamically from Go 1.20+ pclntab and ELF .rela.dyn
(no fixed offsets), fails closed on unexpected instruction counts, and is
idempotent across repeated runs.
"""

import argparse
import hashlib
import json
import os
import struct
import sys


ELF_MAGIC = b"\x7fELF"
PT_LOAD = 1
SHT_RELA = 4
R_AARCH64_RELATIVE = 1027
PCLNTAB_MAGIC_ARM64 = b"\xf1\xff\xff\xff\x00\x00\x04\x08"

MOVZ_X0_439 = 0xD28036E0
MOVZ_X0_48 = 0xD2800600
MOVZ_X1_439 = 0xD28036E1
MOVZ_X1_48 = 0xD2800601
MOVZ_X0_452 = 0xD2803880
MOVZ_X0_53 = 0xD28006A0
MOVZ_X0_434 = 0xD2803640
MOVZ_X2_434 = 0xD2803642
MOVZ_X0_285 = 0xD28023A0
MOVZ_X0_0 = 0xD2800000
MOVN_X0_0 = 0x92800000
MOVZ_X1_38 = 0xD28004C1
MOVZ_X2_38 = 0xD28004C2
NOP = 0xD503201F
SVC_0 = 0xD4000001

RT_SIGACTION_RAW = bytes.fromhex(
    "e00740f9e10b40f9e20f40f9e31340f9c81080d2010000d4e02b00b9c0035fd6"
)
# Skip Go's rt_sigaction(SIGILL) so liblse_compat.so keeps its trap handler.
RT_SIGACTION_PATCH = bytes.fromhex(
    "e08740a9e28f41a91f1000f1c81080d240000054010000d4ff2b00b9c0035fd6"
)
SETSIG_MASK_RAW = bytes.fromhex("03008092e32300f9")
# Unmask SIGILL (bit 3) in Go signal handlers so synchronous SIGILL is not fatal.
SETSIG_MASK_PATCH = bytes.fromhex("03018092e32300f9")

RESOLV_RAW = b"/etc/resolv.conf"
RESOLV_PATCH = b"etc//resolv.conf"


def sha256_bytes(buf: bytes) -> str:
    return hashlib.sha256(buf).hexdigest()


class GoArm64Elf:
    def __init__(self, data: bytearray):
        if data[:4] != ELF_MAGIC or data[4] != 2 or data[5] != 1:
            raise RuntimeError("expected 64-bit little-endian ELF binary")
        self.data = data
        e_phoff, e_shoff = struct.unpack_from("<QQ", data, 32)
        e_phentsize, e_phnum, e_shentsize, e_shnum, e_shstrndx = struct.unpack_from(
            "<HHHHH", data, 54
        )
        self.segs = []
        for i in range(e_phnum):
            off = e_phoff + i * e_phentsize
            p_type, p_flags, p_offset, p_vaddr, _, p_filesz, _, _ = struct.unpack_from(
                "<IIQQQQQQ", data, off
            )
            if p_type == PT_LOAD:
                self.segs.append((p_vaddr, p_offset, p_filesz, p_flags))

        self.rela = {}
        for i in range(e_shnum):
            sh = e_shoff + i * e_shentsize
            _, sh_type, _, _, sh_offset, sh_size = struct.unpack_from(
                "<IIQQQQ", data, sh
            )
            if sh_type == SHT_RELA:
                for r in range(0, sh_size, 24):
                    ro, ri, ra = struct.unpack_from("<QQq", data, sh_offset + r)
                    if (ri & 0xFFFFFFFF) == R_AARCH64_RELATIVE:
                        self.rela[ro] = ra

        self.funcs = {}
        self._parse_pclntab()

    def va_to_off(self, va: int):
        for sv, so, sf, _ in self.segs:
            if sv <= va < sv + sf:
                return so + (va - sv)
        return None

    def off_to_va(self, file_off: int):
        for sv, so, sf, _ in self.segs:
            if so <= file_off < so + sf:
                return sv + (file_off - so)
        return None

    def _parse_pclntab(self):
        pos = 0
        pcln_off = None
        while True:
            idx = self.data.find(PCLNTAB_MAGIC_ARM64, pos)
            if idx < 0:
                break
            nfunc, nfiles = struct.unpack_from("<QQ", self.data, idx + 8)
            if 10000 < nfunc < 600000 and 100 < nfiles < 200000:
                pcln_off = idx
                break
            pos = idx + 4
        if pcln_off is None:
            raise RuntimeError("Go 1.20+ ARM64 pclntab not found")

        (
            nfunc,
            _,
            text_start,
            funcname_off,
            _,
            _,
            _,
            pcln_rel,
        ) = struct.unpack_from("<8Q", self.data, pcln_off + 8)

        ftab = pcln_off + pcln_rel
        funcnames = pcln_off + funcname_off
        raw_funcs = {}
        for i in range(nfunc):
            eoff, foff = struct.unpack_from("<II", self.data, ftab + i * 8)
            neoff = struct.unpack_from("<I", self.data, ftab + (i + 1) * 8)[0]
            noff = struct.unpack_from("<i", self.data, ftab + foff + 4)[0]
            ns = funcnames + noff
            ne = self.data.find(b"\x00", ns)
            fname = self.data[ns:ne].decode("utf-8", errors="replace")
            raw_funcs[fname] = (eoff, neoff - eoff)

        if "runtime.rt_sigaction" not in raw_funcs or "runtime.memmove" not in raw_funcs:
            raise RuntimeError("pclntab sanity check failed: missing core runtime symbols")

        pcln_va = self.off_to_va(pcln_off)
        rt_text = text_start
        if rt_text == 0:
            mod_va = None
            for ro, ra in self.rela.items():
                if ra == pcln_va and self.rela.get(ro + 8) == pcln_va + funcname_off:
                    mod_va = ro
                    break
            if mod_va is None:
                raise RuntimeError("cannot locate runtime.firstmoduledata via .rela.dyn")
            sig_eoff = raw_funcs["runtime.rt_sigaction"][0]
            for delta in range(0, 512, 8):
                cand = self.rela.get(mod_va + delta)
                if cand is None:
                    continue
                fo = self.va_to_off(cand + sig_eoff)
                if fo is not None and struct.pack("<I", SVC_0) in self.data[fo : fo + 48]:
                    rt_text = cand
                    break
        if rt_text == 0:
            raise RuntimeError("failed to resolve runtime.text base")

        for fname, (eoff, sz) in raw_funcs.items():
            fo = self.va_to_off(rt_text + eoff)
            if fo is not None and sz > 0:
                self.funcs[fname] = (fo, sz, rt_text + eoff)

    def read_u32(self, off: int) -> int:
        return struct.unpack_from("<I", self.data, off)[0]

    def write_u32(self, off: int, word: int):
        struct.pack_into("<I", self.data, off, word)


def patch_u32_in_func(elf: GoArm64Elf, fname: str, old_w: int, new_w: int, apply: bool) -> str:
    if fname not in elf.funcs:
        raise RuntimeError(f"missing Go symbol: {fname}")
    base, sz, _ = elf.funcs[fname]
    raw_hits = [base + o for o in range(0, sz, 4) if elf.read_u32(base + o) == old_w]
    patched_hits = [base + o for o in range(0, sz, 4) if elf.read_u32(base + o) == new_w]
    if len(raw_hits) == 0 and len(patched_hits) >= 1:
        return "already"
    if len(raw_hits) != 1:
        raise RuntimeError(
            f"{fname}: expected 1 match for {old_w:#010x}, got {len(raw_hits)} (patched={len(patched_hits)})"
        )
    if apply:
        elf.write_u32(raw_hits[0], new_w)
    return "patched"


def patch_syscalls(elf: GoArm64Elf, apply: bool) -> dict:
    res = {}
    res["syscall.faccessat2"] = patch_u32_in_func(
        elf, "syscall.faccessat2", MOVZ_X0_439, MOVZ_X0_48, apply
    )
    res["unix.Faccessat2"] = patch_u32_in_func(
        elf,
        "google3/third_party/golang/go_sys/unix/unix.Faccessat2",
        MOVZ_X1_439,
        MOVZ_X1_48,
        apply,
    )
    res["syscall.fchmodat2"] = patch_u32_in_func(
        elf, "syscall.fchmodat2", MOVZ_X0_452, MOVZ_X0_53, apply
    )

    # internal/syscall/unix.PidFDOpen: replace MOVZ X0,#434 ; BL syscall.Syscall with MOVZ X2,#38 ; NOP
    fn = "internal/syscall/unix.PidFDOpen"
    base, sz, _ = elf.funcs[fn]
    raw_sites = []
    patched_sites = []
    for o in range(0, sz - 8, 4):
        w0, w1, w2 = elf.read_u32(base + o), elf.read_u32(base + o + 4), elf.read_u32(base + o + 8)
        if w0 == MOVZ_X0_434 and (w1 & 0xFC000000) == 0x94000000 and (w2 & 0xFF00001F) == 0xB4000002:
            raw_sites.append(base + o)
        elif w0 == MOVZ_X2_38 and w1 == NOP and (w2 & 0xFF00001F) == 0xB4000002:
            patched_sites.append(base + o)
    if not raw_sites and len(patched_sites) == 1:
        res["internal.PidFDOpen"] = "already"
    elif len(raw_sites) == 1:
        if apply:
            elf.write_u32(raw_sites[0], MOVZ_X2_38)
            elf.write_u32(raw_sites[0] + 4, NOP)
        res["internal.PidFDOpen"] = "patched"
    else:
        raise RuntimeError(f"{fn}: raw={len(raw_sites)} patched={len(patched_sites)}")

    # unix.PidfdOpen: replace BL Syscall ; LDR X0,[sp+#0x28] ; LDR X1,[sp+#0x38] with NOP ; MOVN X0,#0 ; MOVZ X1,#38
    fn = "google3/third_party/golang/go_sys/unix/unix.PidfdOpen"
    base, sz, _ = elf.funcs[fn]
    raw_sites = []
    patched_sites = []
    for o in range(0, sz - 24, 4):
        if elf.read_u32(base + o) == MOVZ_X2_434:
            w_bl = elf.read_u32(base + o + 12)
            w_ld0 = elf.read_u32(base + o + 16)
            w_ld1 = elf.read_u32(base + o + 20)
            w_cbz = elf.read_u32(base + o + 24)
            if (w_cbz & 0xFF00001F) != 0xB4000001:
                continue
            if (w_bl & 0xFC000000) == 0x94000000 and w_ld0 == 0xF94017E0 and w_ld1 == 0xF9401FE1:
                raw_sites.append(base + o + 12)
            elif w_bl == NOP and w_ld0 == MOVN_X0_0 and w_ld1 == MOVZ_X1_38:
                patched_sites.append(base + o + 12)
    if not raw_sites and len(patched_sites) == 1:
        res["unix.PidfdOpen"] = "already"
    elif len(raw_sites) == 1:
        if apply:
            elf.write_u32(raw_sites[0], NOP)
            elf.write_u32(raw_sites[0] + 4, MOVN_X0_0)
            elf.write_u32(raw_sites[0] + 8, MOVZ_X1_38)
        res["unix.PidfdOpen"] = "patched"
    else:
        raise RuntimeError(f"{fn}: raw={len(raw_sites)} patched={len(patched_sites)}")

    # internal/syscall/unix.CopyFileRange: MOVZ X0,#285 ... BL Syscall6 ; CBNZ X2 -> MOVZ X0,#0 ... MOVZ X2,#38
    fn = "internal/syscall/unix.CopyFileRange"
    base, sz, _ = elf.funcs[fn]
    raw_sites = []
    patched_sites = []
    for o in range(0, sz - 28, 4):
        w0 = elf.read_u32(base + o)
        w_bl = elf.read_u32(base + o + 20)
        w_cbnz = elf.read_u32(base + o + 24)
        if (w_cbnz & 0xFF00001F) != 0xB5000002:
            continue
        if w0 == MOVZ_X0_285 and (w_bl & 0xFC000000) == 0x94000000:
            raw_sites.append(base + o)
        elif w0 == MOVZ_X0_0 and w_bl == MOVZ_X2_38:
            patched_sites.append(base + o)
    if not raw_sites and len(patched_sites) == 1:
        res["internal.CopyFileRange"] = "already"
    elif len(raw_sites) == 1:
        if apply:
            elf.write_u32(raw_sites[0], MOVZ_X0_0)
            elf.write_u32(raw_sites[0] + 20, MOVZ_X2_38)
        res["internal.CopyFileRange"] = "patched"
    else:
        raise RuntimeError(f"{fn}: raw={len(raw_sites)} patched={len(patched_sites)}")

    return res


def patch_userns(elf: GoArm64Elf, apply: bool) -> dict:
    # Treat ENOENT on /proc/sys/user/max_user_namespaces (CONFIG_USER_NS=n) as disabled.
    fn = "google3/devtools/ai/sandbox/exebox.userNamespacesBlocked"
    if fn not in elf.funcs:
        raise RuntimeError(f"missing Go symbol: {fn}")
    base, sz, _ = elf.funcs[fn]
    mov_34 = 0xD2800441
    b_raw = 0x14000006
    b_patched = 0x1400000B

    raw_sites = []
    patched_sites = []
    for o in range(0, sz - 0x48, 4):
        if elf.read_u32(base + o) != mov_34:
            continue
        cbz = elf.read_u32(base + o + 0x14)
        b_ins = elf.read_u32(base + o + 0x20)
        cmp_1 = elf.read_u32(base + o + 0x38)
        if cbz != 0xB4000083 or cmp_1 != 0xF100043F:
            continue
        if b_ins == b_raw:
            raw_sites.append(base + o + 0x20)
        elif b_ins == b_patched:
            patched_sites.append(base + o + 0x20)

    if not raw_sites and len(patched_sites) == 1:
        return {"max_user_namespaces_enoent": "already"}
    if len(raw_sites) != 1:
        raise RuntimeError(f"{fn}: raw={len(raw_sites)} patched={len(patched_sites)}")
    if apply:
        elf.write_u32(raw_sites[0], b_patched)
    return {"max_user_namespaces_enoent": "patched"}


def patch_resolv(elf: GoArm64Elf, apply: bool) -> dict:
    data = elf.data
    bad_neighbors = set(b"/.\\")

    def find_clean(needle: bytes):
        hits = []
        pos = 0
        while True:
            idx = data.find(needle, pos)
            if idx < 0:
                break
            before = data[idx - 1] if idx > 0 else 0
            after = data[idx + len(needle)] if idx + len(needle) < len(data) else 0
            if before not in bad_neighbors and after not in bad_neighbors:
                hits.append(idx)
            pos = idx + 1
        return hits

    raw_hits = find_clean(RESOLV_RAW)
    patched_hits = find_clean(RESOLV_PATCH)
    if not raw_hits and len(patched_hits) == 1:
        return {"resolv_conf": "already"}
    if len(raw_hits) != 1:
        raise RuntimeError(f"resolv: raw={len(raw_hits)} patched={len(patched_hits)}")
    if apply:
        data[raw_hits[0] : raw_hits[0] + len(RESOLV_PATCH)] = RESOLV_PATCH
    return {"resolv_conf": "patched"}


def patch_sigill(elf: GoArm64Elf, apply: bool) -> dict:
    res = {}
    base, sz, _ = elf.funcs["runtime.rt_sigaction"]
    body = bytes(elf.data[base : base + len(RT_SIGACTION_RAW)])
    if body == RT_SIGACTION_PATCH:
        res["rt_sigaction"] = "already"
    elif body == RT_SIGACTION_RAW:
        if apply:
            elf.data[base : base + len(RT_SIGACTION_PATCH)] = RT_SIGACTION_PATCH
        res["rt_sigaction"] = "patched"
    else:
        raise RuntimeError("runtime.rt_sigaction bytes did not match expected signature")

    base, sz, _ = elf.funcs["runtime.setsig"]
    chunk = bytes(elf.data[base : base + sz])
    raw_count = chunk.count(SETSIG_MASK_RAW)
    patched_idx = chunk.find(SETSIG_MASK_PATCH)
    if raw_count == 0 and patched_idx >= 0:
        res["setsig_mask"] = "already"
    elif raw_count == 1:
        raw_idx = chunk.find(SETSIG_MASK_RAW)
        if apply:
            elf.data[base + raw_idx : base + raw_idx + len(SETSIG_MASK_PATCH)] = SETSIG_MASK_PATCH
        res["setsig_mask"] = "patched"
    else:
        raise RuntimeError(f"runtime.setsig sa_mask pattern expected 1 match, got {raw_count}")

    return res


def run_all(target: str, dry_run: bool, verify: bool) -> dict:
    with open(target, "rb") as f:
        raw_bytes = f.read()
    before_sha = sha256_bytes(raw_bytes)
    buf = bytearray(raw_bytes)
    elf = GoArm64Elf(buf)
    apply_changes = not dry_run and not verify

    report = {
        "target": target,
        "size": len(buf),
        "before_sha256": before_sha,
        "groups": {
            "syscalls": patch_syscalls(elf, apply_changes),
            "userns": patch_userns(elf, apply_changes),
            "resolv": patch_resolv(elf, apply_changes),
            "sigill": patch_sigill(elf, apply_changes),
        },
    }

    if verify:
        not_applied = [
            f"{g}.{k}={v}"
            for g, items in report["groups"].items()
            for k, v in items.items()
            if v != "already"
        ]
        if not_applied:
            raise RuntimeError(f"verification failed, unpatched sites: {', '.join(not_applied)}")
        report["status"] = "verified"
    elif dry_run:
        report["status"] = "dry-run-ok"
    else:
        changed = any(
            v == "patched" for items in report["groups"].values() for v in items.values()
        )
        if changed:
            tmp = target + ".tmp"
            with open(tmp, "wb") as f:
                f.write(buf)
            os.chmod(tmp, 0o755)
            os.replace(tmp, target)
            report["after_sha256"] = sha256_bytes(buf)
            report["status"] = "patched"
        else:
            report["after_sha256"] = before_sha
            report["status"] = "already"
    return report


def main():
    p = argparse.ArgumentParser(description="Antigravity ZR AOT binary patcher")
    p.add_argument("binary", help="Path to staged language_server ELF64 ARM64")
    p.add_argument("--dry-run", action="store_true", help="Validate without modifying binary")
    p.add_argument("--verify", action="store_true", help="Fail unless all patches are applied")
    args = p.parse_args()

    try:
        rep = run_all(args.binary, dry_run=args.dry_run, verify=args.verify)
    except Exception as e:
        print(f"[patch_runner] FAIL: {e}", file=sys.stderr)
        sys.exit(1)

    print(json.dumps(rep, indent=2))


if __name__ == "__main__":
    main()
