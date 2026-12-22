/*
 * zr-deb-rewrite: Length-preserving Termux .deb rewriter for Antigravity ZR (com.agy.zr).
 *
 * Invoked automatically by APT via DPkg::Pre-Install-Pkgs (Version 1/2/3) or manually via CLI:
 *   zr-deb-rewrite [file1.deb ...]
 *
 * Rewrites every occurrence of:
 *   "data/data/com.termux"   -> "data/data/com.agy.zr"   (20 bytes == 20 bytes)
 *   "data/user/0/com.termux" -> "data/user/0/com.agy.zr" (22 bytes == 22 bytes)
 * inside both control.tar.* and data.tar.* headers (ustar/GNU/PAX, recalculating 512-byte
 * tar header checksums) and file payloads (ELF DT_RUNPATH/RPATH, shebangs, scripts, symlinks),
 * then recompresses members with fast gzip (-1) and atomically replaces the .deb file.
 *
 * Zero external library dependencies (Bionic libc only). Apache-2.0.
 */

#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

#ifndef PATH_MAX
#define PATH_MAX 4096
#endif

#define ZR_PREFIX "/data/data/com.agy.zr/files/usr"
#define AR_MAGIC "!<arch>\n"
#define AR_MAGIC_LEN 8
#define AR_HDR_LEN 60
#define TAR_BLOCK 512
#define IO_CHUNK 65536
#define MAX_PAT_LEN 22

static const char PAT1_OLD[] = "data/data/com.termux";
static const char PAT1_NEW[] = "data/data/com.agy.zr";
static const char PAT2_OLD[] = "data/user/0/com.termux";
static const char PAT2_NEW[] = "data/user/0/com.agy.zr";

static int replace_in_buf(unsigned char *buf, size_t len) {
    int changed = 0;
    size_t i;
    if (len >= 20) {
        for (i = 0; i + 20 <= len; i++) {
            if (buf[i] == 'd' && memcmp(buf + i, PAT1_OLD, 20) == 0) {
                memcpy(buf + i, PAT1_NEW, 20);
                changed = 1;
                i += 19;
            }
        }
    }
    if (len >= 22) {
        for (i = 0; i + 22 <= len; i++) {
            if (buf[i] == 'd' && memcmp(buf + i, PAT2_OLD, 22) == 0) {
                memcpy(buf + i, PAT2_NEW, 22);
                changed = 1;
                i += 21;
            }
        }
    }
    return changed;
}

static int read_full_fd(int fd, void *buf, size_t n) {
    unsigned char *p = (unsigned char *)buf;
    size_t got = 0;
    while (got < n) {
        ssize_t r = read(fd, p + got, n - got);
        if (r < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        if (r == 0) return (int)got;
        got += (size_t)r;
    }
    return (int)got;
}

static int write_full_fd(int fd, const void *buf, size_t n) {
    const unsigned char *p = (const unsigned char *)buf;
    size_t sent = 0;
    while (sent < n) {
        ssize_t w = write(fd, p + sent, n - sent);
        if (w < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        sent += (size_t)w;
    }
    return 0;
}

static int is_zero_block(const unsigned char *b) {
    for (int i = 0; i < TAR_BLOCK; i++) {
        if (b[i] != 0) return 0;
    }
    return 1;
}

static uint64_t parse_tar_size(const unsigned char *hdr) {
    if (hdr[124] & 0x80) {
        /* GNU base-256 big-endian unsigned integer */
        uint64_t val = hdr[124] & 0x7f;
        for (int i = 125; i < 136; i++) {
            val = (val << 8) | hdr[i];
        }
        return val;
    }
    uint64_t val = 0;
    for (int i = 124; i < 136; i++) {
        unsigned char c = hdr[i];
        if (c == 0 || c == ' ') {
            if (val > 0) break;
            continue;
        }
        if (c >= '0' && c <= '7') {
            val = (val << 3) | (uint64_t)(c - '0');
        }
    }
    return val;
}

static void recompute_tar_checksum(unsigned char *hdr) {
    memset(hdr + 148, ' ', 8);
    unsigned int sum = 0;
    for (int i = 0; i < TAR_BLOCK; i++) {
        sum += hdr[i];
    }
    char chk[16];
    snprintf(chk, sizeof(chk), "%06o", sum);
    memcpy(hdr + 148, chk, 6);
    hdr[154] = '\0';
    hdr[155] = ' ';
}

static int has_substr(const unsigned char *buf, size_t len, const char *needle, size_t nlen) {
    if (len < nlen) return 0;
    for (size_t i = 0; i + nlen <= len; i++) {
        if (buf[i] == (unsigned char)needle[0] && memcmp(buf + i, needle, nlen) == 0) {
            return 1;
        }
    }
    return 0;
}

static void resolve_tool(const char *name, char *out, size_t out_sz) {
    snprintf(out, out_sz, ZR_PREFIX "/bin/%s", name);
    if (access(out, X_OK) == 0) return;
    const char *env_prefix = getenv("PREFIX");
    if (env_prefix && env_prefix[0]) {
        snprintf(out, out_sz, "%s/bin/%s", env_prefix, name);
        if (access(out, X_OK) == 0) return;
    }
    snprintf(out, out_sz, "%s", name);
}

static pid_t spawn_decompress(const char *ext, int in_fd, int quiet_stderr, int *out_read_fd) {
    int pfd[2];
    if (pipe2(pfd, O_CLOEXEC) != 0) return -1;
    pid_t pid = fork();
    if (pid < 0) {
        close(pfd[0]);
        close(pfd[1]);
        return -1;
    }
    if (pid == 0) {
        if (in_fd != STDIN_FILENO) {
            dup2(in_fd, STDIN_FILENO);
            close(in_fd);
        }
        if (pfd[1] != STDOUT_FILENO) {
            dup2(pfd[1], STDOUT_FILENO);
        }
        close(pfd[0]);
        if (pfd[1] != STDOUT_FILENO) close(pfd[1]);
        if (quiet_stderr) {
            int devnull = open("/dev/null", O_WRONLY);
            if (devnull >= 0) {
                dup2(devnull, STDERR_FILENO);
                if (devnull != STDERR_FILENO) close(devnull);
            }
        }

        char tool[256];
        if (strcmp(ext, ".xz") == 0) {
            resolve_tool("xz", tool, sizeof(tool));
            execlp(tool, tool, "-dc", (char *)NULL);
        } else if (strcmp(ext, ".gz") == 0) {
            resolve_tool("gzip", tool, sizeof(tool));
            execlp(tool, tool, "-dc", (char *)NULL);
        } else if (strcmp(ext, ".zst") == 0) {
            resolve_tool("zstd", tool, sizeof(tool));
            execlp(tool, tool, "-dc", "-q", (char *)NULL);
        } else if (strcmp(ext, ".bz2") == 0) {
            resolve_tool("bzip2", tool, sizeof(tool));
            execlp(tool, tool, "-dc", (char *)NULL);
        } else {
            _exit(127);
        }
        _exit(127);
    }
    close(pfd[1]);
    *out_read_fd = pfd[0];
    return pid;
}

static int have_tool(const char *name) {
    char tool[256];
    snprintf(tool, sizeof(tool), ZR_PREFIX "/bin/%s", name);
    if (access(tool, X_OK) == 0) return 1;
    const char *env_prefix = getenv("PREFIX");
    if (env_prefix && env_prefix[0]) {
        snprintf(tool, sizeof(tool), "%s/bin/%s", env_prefix, name);
        if (access(tool, X_OK) == 0) return 1;
    }
    return 0;
}

static pid_t spawn_fast_compress(int out_fd, int use_zstd, int *in_write_fd) {
    int pfd[2];
    if (pipe2(pfd, O_CLOEXEC) != 0) return -1;
    pid_t pid = fork();
    if (pid < 0) {
        close(pfd[0]);
        close(pfd[1]);
        return -1;
    }
    if (pid == 0) {
        if (pfd[0] != STDIN_FILENO) {
            dup2(pfd[0], STDIN_FILENO);
        }
        if (out_fd != STDOUT_FILENO) {
            dup2(out_fd, STDOUT_FILENO);
            close(out_fd);
        }
        if (pfd[0] != STDIN_FILENO) close(pfd[0]);
        close(pfd[1]);

        char tool[256];
        if (use_zstd) {
            resolve_tool("zstd", tool, sizeof(tool));
            execlp(tool, tool, "-1", "-q", "-c", (char *)NULL);
        } else {
            resolve_tool("gzip", tool, sizeof(tool));
            execlp(tool, tool, "-1", "-c", (char *)NULL);
        }
        _exit(127);
    }
    close(pfd[0]);
    *in_write_fd = pfd[1];
    return pid;
}

static int wait_child_ok(pid_t pid) {
    int st = 0;
    while (waitpid(pid, &st, 0) < 0) {
        if (errno != EINTR) return -1;
    }
    return (WIFEXITED(st) && WEXITSTATUS(st) == 0) ? 0 : -1;
}

/* Stream a tar archive from in_fd to out_fd, rewriting all com.termux paths and header checksums. */
static int rewrite_tar_stream(int in_fd, int out_fd, int *any_changed) {
    unsigned char hdr[TAR_BLOCK];
    unsigned char *buf = (unsigned char *)malloc(IO_CHUNK + MAX_PAT_LEN);
    if (!buf) return -1;

    int rc = 0;
    while (1) {
        int r = read_full_fd(in_fd, hdr, TAR_BLOCK);
        if (r == 0) break;
        if (r != TAR_BLOCK) {
            rc = -1;
            break;
        }
        if (is_zero_block(hdr)) {
            if (write_full_fd(out_fd, hdr, TAR_BLOCK) != 0) {
                rc = -1;
                break;
            }
            continue;
        }

        uint64_t fsize = parse_tar_size(hdr);
        /* Rewrite path/linkname/prefix fields in tar header without touching checksum bytes [148..155]. */
        int hchg = 0;
        if (replace_in_buf(hdr, 148)) hchg = 1;
        if (replace_in_buf(hdr + 156, TAR_BLOCK - 156)) hchg = 1;
        if (hchg) {
            recompute_tar_checksum(hdr);
            if (any_changed) *any_changed = 1;
        }
        if (write_full_fd(out_fd, hdr, TAR_BLOCK) != 0) {
            rc = -1;
            break;
        }

        /* Stream file content (fsize bytes) with overlap window for boundary-safe replacement. */
        uint64_t rem = fsize;
        size_t carry = 0;
        const size_t tail_keep = MAX_PAT_LEN - 1;
        while (rem > 0) {
            size_t want = rem > IO_CHUNK ? IO_CHUNK : (size_t)rem;
            int got = read_full_fd(in_fd, buf + carry, want);
            if (got != (int)want) {
                rc = -1;
                break;
            }
            rem -= want;
            size_t total = carry + want;
            if (replace_in_buf(buf, total) && any_changed) {
                *any_changed = 1;
            }
            if (rem > 0 && total > tail_keep) {
                size_t flush_n = total - tail_keep;
                if (write_full_fd(out_fd, buf, flush_n) != 0) {
                    rc = -1;
                    break;
                }
                memmove(buf, buf + flush_n, tail_keep);
                carry = tail_keep;
            } else if (rem == 0) {
                if (write_full_fd(out_fd, buf, total) != 0) {
                    rc = -1;
                    break;
                }
                carry = 0;
            } else {
                carry = total;
            }
        }
        if (rc != 0) break;

        /* Copy trailing tar 512-byte alignment padding verbatim. */
        size_t pad = (size_t)((TAR_BLOCK - (fsize % TAR_BLOCK)) % TAR_BLOCK);
        if (pad > 0) {
            int got = read_full_fd(in_fd, buf, pad);
            if (got != (int)pad || write_full_fd(out_fd, buf, pad) != 0) {
                rc = -1;
                break;
            }
        }
    }

    free(buf);
    return rc;
}

/* Quick probe on a compressed data.tar.* member to skip already-rewritten .debs in <1ms. */
static int probe_member_already_zr(int mem_fd, const char *ext) {
    int read_fd = -1;
    pid_t dpid = -1;
    if (ext[0] == '\0') {
        read_fd = mem_fd;
    } else {
        dpid = spawn_decompress(ext, mem_fd, 1, &read_fd);
        if (dpid < 0) return 0;
    }

    int saw_zr = 0;
    int saw_termux = 0;
    unsigned char hdr[TAR_BLOCK];
    /* Inspect up to first 12 tar entries' headers */
    for (int i = 0; i < 12; i++) {
        int r = read_full_fd(read_fd, hdr, TAR_BLOCK);
        if (r != TAR_BLOCK || is_zero_block(hdr)) break;
        if (has_substr(hdr, TAR_BLOCK, PAT1_OLD, 20) || has_substr(hdr, TAR_BLOCK, PAT2_OLD, 22)) {
            saw_termux = 1;
            break;
        }
        if (has_substr(hdr, TAR_BLOCK, PAT1_NEW, 20) || has_substr(hdr, TAR_BLOCK, PAT2_NEW, 22)) {
            saw_zr = 1;
        }
        uint64_t fsize = parse_tar_size(hdr);
        if (fsize > UINT64_MAX - TAR_BLOCK) break;
        uint64_t skip = ((fsize + TAR_BLOCK - 1) / TAR_BLOCK) * TAR_BLOCK;
        unsigned char sink[4096];
        while (skip > 0) {
            size_t want = skip > sizeof(sink) ? sizeof(sink) : (size_t)skip;
            int g = read_full_fd(read_fd, sink, want);
            if (g <= 0) {
                skip = 0;
                i = 12;
                break;
            }
            skip -= (uint64_t)g;
        }
    }

    if (dpid > 0) {
        close(read_fd);
        int st = 0;
        while (waitpid(dpid, &st, 0) < 0 && errno == EINTR) {}
    }
    return (saw_zr && !saw_termux);
}

static int write_ar_member_from_file(int out_ar_fd, const char *name, const char *src_path, const char *mtime, const char *mode) {
    struct stat st;
    if (stat(src_path, &st) != 0) return -1;
    char hdr[AR_HDR_LEN + 1];
    snprintf(hdr, sizeof(hdr), "%-16.16s%-12.12s%-6s%-6s%-8.8s%-10lld`\n",
             name, mtime, "0", "0", mode, (long long)st.st_size);
    if (write_full_fd(out_ar_fd, hdr, AR_HDR_LEN) != 0) return -1;

    int in_fd = open(src_path, O_RDONLY | O_CLOEXEC);
    if (in_fd < 0) return -1;
    unsigned char buf[IO_CHUNK];
    ssize_t r;
    int rc = 0;
    while ((r = read(in_fd, buf, sizeof(buf))) > 0) {
        if (write_full_fd(out_ar_fd, buf, (size_t)r) != 0) {
            rc = -1;
            break;
        }
    }
    if (r < 0) rc = -1;
    close(in_fd);
    if (rc != 0) return -1;
    if ((st.st_size & 1) != 0) {
        const char nl = '\n';
        if (write_full_fd(out_ar_fd, &nl, 1) != 0) return -1;
    }
    return 0;
}

static const char *tar_member_ext(const char *name, int *is_control_or_data, char *base_out, size_t base_sz) {
    *is_control_or_data = 0;
    if (strncmp(name, "control.tar", 11) == 0) {
        *is_control_or_data = 1;
        snprintf(base_out, base_sz, "control.tar");
        return name + 11;
    }
    if (strncmp(name, "data.tar", 8) == 0) {
        *is_control_or_data = 2;
        snprintf(base_out, base_sz, "data.tar");
        return name + 8;
    }
    return "";
}

static int rewrite_deb(const char *deb_path) {
    struct stat orig_st;
    if (stat(deb_path, &orig_st) != 0 || !S_ISREG(orig_st.st_mode)) {
        return 0;
    }

    int in_fd = open(deb_path, O_RDONLY | O_CLOEXEC);
    if (in_fd < 0) {
        fprintf(stderr, "zr-deb-rewrite: cannot open %s: %s\n", deb_path, strerror(errno));
        return -1;
    }

    char magic[AR_MAGIC_LEN];
    if (read_full_fd(in_fd, magic, AR_MAGIC_LEN) != AR_MAGIC_LEN || memcmp(magic, AR_MAGIC, AR_MAGIC_LEN) != 0) {
        close(in_fd);
        return 0; /* not an ar/.deb archive */
    }

    /* Pass 1: quick check on data.tar.* to skip already-rewritten .deb files. */
    off_t pos = AR_MAGIC_LEN;
    while (pos < orig_st.st_size) {
        char ahdr[AR_HDR_LEN];
        if (lseek(in_fd, pos, SEEK_SET) != pos) break;
        if (read_full_fd(in_fd, ahdr, AR_HDR_LEN) != AR_HDR_LEN) break;
        if (ahdr[58] != '`' || ahdr[59] != '\n') break;
        char name[17];
        memcpy(name, ahdr, 16);
        name[16] = '\0';
        for (int k = 15; k >= 0 && (name[k] == ' ' || name[k] == '/'); k--) name[k] = '\0';
        char szs[11];
        memcpy(szs, ahdr + 48, 10);
        szs[10] = '\0';
        long long msize = strtoll(szs, NULL, 10);
        if (msize < 0) break;

        int kind = 0;
        char base[32];
        const char *ext = tar_member_ext(name, &kind, base, sizeof(base));
        if (kind == 2) {
            /* Extract data member temporarily or pipe subrange for quick probe */
            char probe_tmp[PATH_MAX];
            int pn = snprintf(probe_tmp, sizeof(probe_tmp), "%s.zr-probe.%d", deb_path, (int)getpid());
            int pfd = (pn > 0 && (size_t)pn < sizeof(probe_tmp))
                    ? open(probe_tmp, O_CREAT | O_TRUNC | O_RDWR | O_CLOEXEC, 0600)
                    : -1;
            if (pfd >= 0) {
                /* Only need first 128 KB of compressed stream to probe first headers */
                long long cap = msize < 131072 ? msize : 131072;
                unsigned char pbuf[16384];
                long long prem = cap;
                while (prem > 0) {
                    size_t w = prem > (long long)sizeof(pbuf) ? sizeof(pbuf) : (size_t)prem;
                    int g = read_full_fd(in_fd, pbuf, w);
                    if (g <= 0) break;
                    write_full_fd(pfd, pbuf, (size_t)g);
                    prem -= g;
                }
                lseek(pfd, 0, SEEK_SET);
                int already = probe_member_already_zr(pfd, ext);
                close(pfd);
                unlink(probe_tmp);
                if (already) {
                    close(in_fd);
                    return 0;
                }
            }
            break;
        }
        pos += AR_HDR_LEN + msize + (msize & 1);
    }

    /* Pass 2: Full atomic rewrite into <deb_path>.zr-tmp.<pid> */
    char out_tmp[PATH_MAX];
    char mem_in_tmp[PATH_MAX];
    char mem_out_tmp[PATH_MAX];
    int n1 = snprintf(out_tmp, sizeof(out_tmp), "%s.zr-tmp.%d", deb_path, (int)getpid());
    int n2 = snprintf(mem_in_tmp, sizeof(mem_in_tmp), "%s.zr-in.%d", deb_path, (int)getpid());
    int n3 = snprintf(mem_out_tmp, sizeof(mem_out_tmp), "%s.zr-out.%d", deb_path, (int)getpid());
    if (n1 <= 0 || (size_t)n1 >= sizeof(out_tmp)
            || n2 <= 0 || (size_t)n2 >= sizeof(mem_in_tmp)
            || n3 <= 0 || (size_t)n3 >= sizeof(mem_out_tmp)) {
        fprintf(stderr, "zr-deb-rewrite: path too long: %s\n", deb_path);
        close(in_fd);
        return -1;
    }

    int out_ar_fd = open(out_tmp, O_CREAT | O_TRUNC | O_WRONLY | O_CLOEXEC, 0644);
    if (out_ar_fd < 0) {
        fprintf(stderr, "zr-deb-rewrite: cannot create %s: %s\n", out_tmp, strerror(errno));
        close(in_fd);
        return -1;
    }

    int rc = 0;
    int any_changed = 0;
    if (write_full_fd(out_ar_fd, AR_MAGIC, AR_MAGIC_LEN) != 0) rc = -1;

    pos = AR_MAGIC_LEN;
    unsigned char *copy_buf = (unsigned char *)malloc(IO_CHUNK);
    if (!copy_buf) rc = -1;

    while (rc == 0 && pos < orig_st.st_size) {
        char ahdr[AR_HDR_LEN];
        if (lseek(in_fd, pos, SEEK_SET) != pos) { rc = -1; break; }
        int hr = read_full_fd(in_fd, ahdr, AR_HDR_LEN);
        if (hr == 0) break;
        if (hr != AR_HDR_LEN || ahdr[58] != '`' || ahdr[59] != '\n') { rc = -1; break; }

        char name[17], mtime[13], mode[9], szs[11];
        memcpy(name, ahdr, 16); name[16] = '\0';
        for (int k = 15; k >= 0 && (name[k] == ' ' || name[k] == '/'); k--) name[k] = '\0';
        memcpy(mtime, ahdr + 16, 12); mtime[12] = '\0';
        memcpy(mode, ahdr + 40, 8); mode[8] = '\0';
        memcpy(szs, ahdr + 48, 10); szs[10] = '\0';
        long long msize = strtoll(szs, NULL, 10);
        if (msize < 0) { rc = -1; break; }

        int kind = 0;
        char base[32];
        const char *ext = tar_member_ext(name, &kind, base, sizeof(base));

        if (kind == 0) {
            /* Copy non-tar member (e.g. debian-binary) verbatim */
            if (write_full_fd(out_ar_fd, ahdr, AR_HDR_LEN) != 0) { rc = -1; break; }
            long long rem = msize;
            while (rem > 0) {
                size_t w = rem > IO_CHUNK ? IO_CHUNK : (size_t)rem;
                int g = read_full_fd(in_fd, copy_buf, w);
                if (g != (int)w || write_full_fd(out_ar_fd, copy_buf, w) != 0) { rc = -1; break; }
                rem -= g;
            }
            if (rc == 0 && (msize & 1) != 0) {
                const char nl = '\n';
                if (write_full_fd(out_ar_fd, &nl, 1) != 0) rc = -1;
            }
        } else {
            /* Extract member to mem_in_tmp */
            int mfd = open(mem_in_tmp, O_CREAT | O_TRUNC | O_RDWR | O_CLOEXEC, 0600);
            if (mfd < 0) { rc = -1; break; }
            long long rem = msize;
            while (rem > 0) {
                size_t w = rem > IO_CHUNK ? IO_CHUNK : (size_t)rem;
                int g = read_full_fd(in_fd, copy_buf, w);
                if (g != (int)w || write_full_fd(mfd, copy_buf, w) != 0) { rc = -1; break; }
                rem -= g;
            }
            if (rc != 0) { close(mfd); break; }
            lseek(mfd, 0, SEEK_SET);

            int tar_in_fd = -1;
            pid_t dpid = -1;
            if (ext[0] == '\0') {
                tar_in_fd = mfd;
            } else {
                dpid = spawn_decompress(ext, mfd, 0, &tar_in_fd);
                close(mfd);
                if (dpid < 0) { rc = -1; break; }
            }

            int mout_fd = open(mem_out_tmp, O_CREAT | O_TRUNC | O_WRONLY | O_CLOEXEC, 0600);
            if (mout_fd < 0) {
                if (dpid > 0) { close(tar_in_fd); wait_child_ok(dpid); } else close(tar_in_fd);
                rc = -1;
                break;
            }

            int tar_out_fd = -1;
            pid_t cpid = -1;
            char new_member_name[32];
            if (ext[0] == '\0') {
                tar_out_fd = mout_fd;
                snprintf(new_member_name, sizeof(new_member_name), "%s", base);
            } else {
                int use_zstd = have_tool("zstd");
                cpid = spawn_fast_compress(mout_fd, use_zstd, &tar_out_fd);
                close(mout_fd);
                if (cpid < 0) {
                    if (dpid > 0) { close(tar_in_fd); wait_child_ok(dpid); } else close(tar_in_fd);
                    rc = -1;
                    break;
                }
                snprintf(new_member_name, sizeof(new_member_name), "%s.%s", base, use_zstd ? "zst" : "gz");
            }

            int trc = rewrite_tar_stream(tar_in_fd, tar_out_fd, &any_changed);
            close(tar_in_fd);
            close(tar_out_fd);
            if (dpid > 0 && wait_child_ok(dpid) != 0) trc = -1;
            if (cpid > 0 && wait_child_ok(cpid) != 0) trc = -1;

            if (trc != 0) {
                rc = -1;
                break;
            }
            if (write_ar_member_from_file(out_ar_fd, new_member_name, mem_out_tmp, mtime, mode) != 0) {
                rc = -1;
                break;
            }
        }
        pos += AR_HDR_LEN + msize + (msize & 1);
    }

    free(copy_buf);
    close(in_fd);
    if (rc == 0 && fsync(out_ar_fd) != 0) rc = -1;
    close(out_ar_fd);
    unlink(mem_in_tmp);
    unlink(mem_out_tmp);

    if (rc != 0) {
        unlink(out_tmp);
        fprintf(stderr, "zr-deb-rewrite: failed rewriting %s\n", deb_path);
        return -1;
    }
    if (!any_changed) {
        unlink(out_tmp);
        return 0;
    }
    chmod(out_tmp, 0644);
    if (rename(out_tmp, deb_path) != 0) {
        fprintf(stderr, "zr-deb-rewrite: rename failed for %s: %s\n", deb_path, strerror(errno));
        unlink(out_tmp);
        return -1;
    }
    return 0;
}

int main(int argc, char **argv) {
    signal(SIGPIPE, SIG_IGN);
    int errors = 0;
    if (argc > 1) {
        for (int i = 1; i < argc; i++) {
            if (rewrite_deb(argv[i]) != 0) errors++;
        }
        return errors ? 1 : 0;
    }

    /* DPkg::Pre-Install-Pkgs mode: supports Version 1 (plain /path.deb) and Version 2/3 (<pkg> ... /path.deb). */
    char line[4096];
    int rewritten = 0;
    while (fgets(line, sizeof(line), stdin) != NULL) {
        size_t len = strlen(line);
        while (len > 0 && (line[len - 1] == '\n' || line[len - 1] == '\r' || line[len - 1] == ' ' || line[len - 1] == '\t')) {
            line[--len] = '\0';
        }
        if (len < 5 || strcmp(line + len - 4, ".deb") != 0) continue;
        /* Extract either the whole line (Version 1) or the final whitespace-separated /path.deb token (Version 2/3). */
        const char *deb_path = line;
        if (line[0] != '/') {
            const char *last_sp = strrchr(line, ' ');
            const char *last_tab = strrchr(line, '\t');
            const char *sep = (last_tab && (!last_sp || last_tab > last_sp)) ? last_tab : last_sp;
            if (!sep || sep[1] != '/') continue;
            deb_path = sep + 1;
        }
        if (rewrite_deb(deb_path) != 0) {
            errors++;
        } else {
            rewritten++;
        }
    }
    if (rewritten > 0 && errors == 0) {
        fprintf(stderr, "[antigravity-zr] Rewrote %d package(s) for com.agy.zr prefix.\n", rewritten);
    }
    return errors ? 1 : 0;
}
