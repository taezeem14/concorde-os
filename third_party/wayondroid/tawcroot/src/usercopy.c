/* See include/usercopy.h. */

#include <stddef.h>
#include <stdint.h>
#include <sys/mman.h>
#include <sys/uio.h>

#include "errno_neg.h"
#include "usercopy.h"
#include "raw_sys.h"
#include "sysnr.h"
#include "tawc_uapi.h"

int tawc_usercopy_works = 0;
static int tawc_usercopy_pipe = 0;

/* Chunk size for pipe2 fallback transfers (always fits inside a fresh
 * Linux pipe's atomic PIPE_BUF capacity with O_NONBLOCK). */
#define PIPE_CHUNK 4096u

static inline uintptr_t untag_guest_addr(uintptr_t addr)
{
#if defined(__aarch64__)
	/* Strip ARM64 TBI top-byte tag (bits 63..56) for user-space pointers
	 * (bit 55 == 0) so pre-5.4 kernels (e.g. Linux 4.4 on Android 9) whose
	 * access_ok() does not untag still validate tagged Scudo/Bionic pointers.
	 * Keep kernel addresses (bit 55 == 1) intact so the kernel EFAULTs them. */
	if ((addr & (1ULL << 55)) == 0)
		addr &= 0x00ffffffffffffffULL;
#endif
	return addr;
}

#define TAWC_MADV_WIPEONFORK 18

/* process_vm_{read,write}v address our VM through any task in our
 * thread group, so the tgid works for every thread. It is cached on a
 * MADV_WIPEONFORK page: a forked child (new VM) reads 0 and falls back
 * to a per-call gettid, which is always right, and only writers that
 * are known to own a fresh VM refill it (init, the trapped-clone
 * child). Never refill lazily on a 0 read: a vfork child shares this
 * page with its parent and would leave its own pid behind after its
 * execve. */
static volatile long *g_self_pid;

static long current_task_id(void)
{
	long t = TAWC_RAW(TAWC_SYS_gettid, 0, 0, 0, 0, 0, 0);
	return t > 0 ? t : 0;
}

static long self_task(void)
{
	long p = g_self_pid ? *g_self_pid : 0;
	return p ? p : current_task_id();
}

void tawc_usercopy_refresh_pid(void)
{
	if (g_self_pid) *g_self_pid = TAWC_RAW(TAWC_SYS_getpid, 0, 0, 0, 0, 0, 0);
}

static void pid_cache_init(void)
{
	if (g_self_pid) {
		tawc_usercopy_refresh_pid();
		return;
	}
	long m = TAWC_RAW(TAWC_SYS_mmap, 0, 4096, PROT_READ | PROT_WRITE,
			  MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
	if (m < 0 && m > -4096) return;
	if (TAWC_RAW(TAWC_SYS_madvise, m, 4096, TAWC_MADV_WIPEONFORK, 0, 0, 0) < 0) {
		(void)TAWC_RAW(TAWC_SYS_munmap, m, 4096, 0, 0, 0, 0);
		return;
	}
	g_self_pid = (volatile long *)m;
	tawc_usercopy_refresh_pid();
}

/* One process_vm_{read,write}v. A cached tgid whose leader thread has
 * exited (zombie leader, live siblings) has no mm: ESRCH. Retry those
 * by tid. */
static long vm_rw(long nr, struct iovec *liov, struct iovec *riov)
{
	long rv = TAWC_RAW(nr, self_task(), (long)liov, 1, (long)riov, 1, 0);
	if (rv == TAWC_ESRCH)
		rv = TAWC_RAW(nr, current_task_id(), (long)liov, 1,
			      (long)riov, 1, 0);
	return rv;
}

/* Kernel-validated guest memory copy via a transient O_NONBLOCK pipe2.
 * Used when process_vm_{read,write}v is blocked (Android 9 API 28 Zygote
 * seccomp or restrictive OEM policies). Unlike a bare pointer dereference,
 * write(2)/read(2) run through the kernel's copy_from_user()/copy_to_user()
 * and return -EFAULT cleanly on unmapped or read-only guest addresses
 * instead of raising a fatal SIGSEGV inside our SIGSYS handler. */
static long pipe_copy_range_from_guest(const int p[2], unsigned char *dst,
				       const void *guest_src, size_t len)
{
	size_t done = 0;
	while (done < len) {
		size_t chunk = len - done;
		if (chunk > PIPE_CHUNK) chunk = PIPE_CHUNK;
		uintptr_t src = untag_guest_addr((uintptr_t)guest_src + done);
		long w;
		do {
			w = TAWC_RAW(TAWC_SYS_write, p[1], (long)src,
				     (long)chunk, 0, 0, 0);
		} while (w == TAWC_EINTR);
		if (w <= 0)
			return done > 0 ? (long)done : TAWC_EFAULT;
		size_t got = 0;
		while (got < (size_t)w) {
			long r = TAWC_RAW(TAWC_SYS_read, p[0],
					  (long)(dst + done + got),
					  (long)((size_t)w - got), 0, 0, 0);
			if (r == TAWC_EINTR) continue;
			if (r <= 0)
				return done + got > 0 ? (long)(done + got)
						      : TAWC_EFAULT;
			got += (size_t)r;
		}
		done += got;
		if ((size_t)w < chunk) break;
	}
	return (long)done;
}

static long pipe_read_guest(void *dst, size_t len, const void *guest_src)
{
	if (len == 0) return 0;
	int p[2];
	if (TAWC_RAW(TAWC_SYS_pipe2, (long)p, O_CLOEXEC | O_NONBLOCK,
		     0, 0, 0, 0) < 0)
		return TAWC_EFAULT;
	long got = pipe_copy_range_from_guest(p, (unsigned char *)dst,
					      guest_src, len);
	(void)TAWC_RAW(TAWC_SYS_close, p[0], 0, 0, 0, 0, 0);
	(void)TAWC_RAW(TAWC_SYS_close, p[1], 0, 0, 0, 0, 0);
	return got;
}

static long pipe_write_guest(void *guest_dst, const void *src, size_t len)
{
	if (len == 0) return 0;
	int p[2];
	if (TAWC_RAW(TAWC_SYS_pipe2, (long)p, O_CLOEXEC | O_NONBLOCK,
		     0, 0, 0, 0) < 0)
		return TAWC_EFAULT;
	size_t done = 0;
	long ret = 0;
	while (done < len) {
		size_t chunk = len - done;
		if (chunk > PIPE_CHUNK) chunk = PIPE_CHUNK;
		size_t sent = 0;
		while (sent < chunk) {
			long w = TAWC_RAW(TAWC_SYS_write, p[1],
					  (long)((const unsigned char *)src + done + sent),
					  (long)(chunk - sent), 0, 0, 0);
			if (w == TAWC_EINTR) continue;
			if (w <= 0) { ret = TAWC_EFAULT; goto done; }
			sent += (size_t)w;
		}
		size_t got = 0;
		while (got < sent) {
			uintptr_t dst = untag_guest_addr((uintptr_t)guest_dst + done + got);
			long r = TAWC_RAW(TAWC_SYS_read, p[0], (long)dst,
					  (long)(sent - got), 0, 0, 0);
			if (r == TAWC_EINTR) continue;
			if (r <= 0) { ret = TAWC_EFAULT; goto done; }
			got += (size_t)r;
		}
		done += got;
	}
done:
	(void)TAWC_RAW(TAWC_SYS_close, p[0], 0, 0, 0, 0, 0);
	(void)TAWC_RAW(TAWC_SYS_close, p[1], 0, 0, 0, 0, 0);
	return ret;
}

long tawc_usercopy_init(void)
{
	/* On Android 9 (API 28) Zygote seccomp blocks process_vm_{read,write}v.
	 * Use the kernel-validated pipe2 transport directly without risking an
	 * OEM SECCOMP_RET_KILL on process_vm_*. */
	if (!tawc_legacy_seccomp) {
		char src = 'x';
		char dst = 0;
		char wr_dst = 0;
		struct iovec liov = { .iov_base = &dst, .iov_len = 1 };
		struct iovec riov = { .iov_base = &src, .iov_len = 1 };
		pid_cache_init();
		long rrv = vm_rw(TAWC_SYS_process_vm_readv, &liov, &riov);
		struct iovec wliov = { .iov_base = &src, .iov_len = 1 };
		struct iovec wriov = { .iov_base = &wr_dst, .iov_len = 1 };
		long wrv = (rrv == 1 && dst == 'x')
			? vm_rw(TAWC_SYS_process_vm_writev, &wliov, &wriov)
			: rrv;
		if (rrv == 1 && dst == 'x' && wrv == 1 && wr_dst == 'x') {
			tawc_usercopy_pipe = 0;
			tawc_usercopy_works = 1;
			return 0;
		}
	}

	int p[2];
	long prv = TAWC_RAW(TAWC_SYS_pipe2, (long)p, O_CLOEXEC | O_NONBLOCK,
			    0, 0, 0, 0);
	if (prv == 0) {
		(void)TAWC_RAW(TAWC_SYS_close, p[0], 0, 0, 0, 0, 0);
		(void)TAWC_RAW(TAWC_SYS_close, p[1], 0, 0, 0, 0, 0);
		tawc_usercopy_pipe = 1;
		tawc_usercopy_works = 1;
		return 0;
	}
	return prv < 0 ? prv : TAWC_ENOSYS;
}

/* Read up to `len` bytes from a guest address. Returns bytes read or
 * -errno. Never falls back to a bare dereference. */
static long readv_guest(void *dst, size_t len, const void *src)
{
	if (!tawc_usercopy_works) return TAWC_EFAULT;
	if (tawc_usercopy_pipe)
		return pipe_read_guest(dst, len, src);
	struct iovec liov = { .iov_base = dst,        .iov_len = len };
	struct iovec riov = { .iov_base = (void *)src, .iov_len = len };
	return vm_rw(TAWC_SYS_process_vm_readv, &liov, &riov);
}

/* Chunk for string reads. Paths are almost always shorter, so one
 * syscall usually finds the NUL. */
#define STR_CHUNK 512u
#define STR_PAGE  4096u

long tawc_copy_string_from_guest(char *dst, size_t cap,
				 const char *guest_src)
{
	if (!dst || cap == 0) return TAWC_EFAULT;
	if (!guest_src) return TAWC_EFAULT;
	if (!tawc_usercopy_works) return TAWC_EFAULT;
	if (tawc_usercopy_pipe) {
		int p[2];
		if (TAWC_RAW(TAWC_SYS_pipe2, (long)p, O_CLOEXEC | O_NONBLOCK,
			     0, 0, 0, 0) < 0)
			return TAWC_EFAULT;
		size_t off = 0;
		long ret = TAWC_ENAMETOOLONG;
		while (off < cap) {
			size_t want = cap - off;
			if (want > STR_CHUNK) want = STR_CHUNK;
			uintptr_t at = untag_guest_addr((uintptr_t)guest_src + off);
			size_t head = STR_PAGE - (at & (STR_PAGE - 1));
			if (want > head) want = head;
			long w;
			do {
				w = TAWC_RAW(TAWC_SYS_write, p[1], (long)at,
					     (long)want, 0, 0, 0);
			} while (w == TAWC_EINTR);
			if (w <= 0) { ret = TAWC_EFAULT; break; }
			size_t got = 0;
			while (got < (size_t)w) {
				long r = TAWC_RAW(TAWC_SYS_read, p[0],
						  (long)(dst + off + got),
						  (long)((size_t)w - got),
						  0, 0, 0);
				if (r == TAWC_EINTR) continue;
				if (r <= 0) { ret = TAWC_EFAULT; goto str_pipe_done; }
				got += (size_t)r;
			}
			for (size_t i = 0; i < got; i++) {
				if (dst[off + i] == 0) {
					ret = (long)(off + i);  /* len excl NUL */
					goto str_pipe_done;
				}
			}
			off += got;
			if (got < want) { ret = TAWC_EFAULT; break; }
		}
str_pipe_done:
		(void)TAWC_RAW(TAWC_SYS_close, p[0], 0, 0, 0, 0, 0);
		(void)TAWC_RAW(TAWC_SYS_close, p[1], 0, 0, 0, 0, 0);
		return ret;
	}

	/* The kernel only completes whole iovec elements, so a chunk that
	 * runs into an unmapped page must be split at the page boundary
	 * for the mapped head to come back as a partial read instead of
	 * EFAULT for the whole chunk. 4 KiB is the smallest page size we
	 * run on; splitting finer on 16 KiB kernels is harmless. */
	size_t off = 0;
	while (off < cap) {
		size_t want = cap - off;
		if (want > STR_CHUNK) want = STR_CHUNK;
		uintptr_t at = (uintptr_t)guest_src + off;
		size_t head = STR_PAGE - (at & (STR_PAGE - 1));
		if (head > want) head = want;
		struct iovec liov = { .iov_base = dst + off, .iov_len = want };
		struct iovec riov[2] = {
			{ .iov_base = (void *)at,          .iov_len = head },
			{ .iov_base = (void *)(at + head), .iov_len = want - head },
		};
		long got = TAWC_RAW(TAWC_SYS_process_vm_readv, self_task(),
				    (long)&liov, 1, (long)riov,
				    head < want ? 2 : 1, 0);
		if (got == TAWC_ESRCH)
			got = TAWC_RAW(TAWC_SYS_process_vm_readv,
				       current_task_id(), (long)&liov, 1,
				       (long)riov, head < want ? 2 : 1, 0);
		if (got <= 0) return TAWC_EFAULT;
		for (long i = 0; i < got; i++) {
			if (dst[off + i] == 0) {
				return (long)(off + i);  /* len excl NUL */
			}
		}
		off += (size_t)got;
		if ((size_t)got < want) return TAWC_EFAULT;  /* ran off the mapping */
	}
	return TAWC_ENAMETOOLONG;
}

long tawc_copy_from_guest(void *dst, size_t n, const void *guest_src)
{
	if (!dst || !guest_src) return TAWC_EFAULT;
	long got = readv_guest(dst, n, guest_src);
	if (got < 0) return TAWC_EFAULT;
	if ((size_t)got != n) return TAWC_EFAULT;
	return 0;
}

long tawc_copy_to_guest(void *guest_dst, const void *src, size_t n)
{
	/* Even under the shared-VM model (guest manual-loaded into our own
	 * address space), a bare deref is unsafe: the guest may pass a NULL
	 * or unmapped output pointer and the kernel's contract is to return
	 * -EFAULT, not deliver SIGSEGV synchronously into our SIGSYS handler.
	 * Route through process_vm_writev (or pipe2 when legacy seccomp blocks
	 * process_vm_*) — the kernel validates the destination and reports
	 * -EFAULT cleanly. (Reviewed findings B1+B6.) */
	if (!guest_dst || !src) return TAWC_EFAULT;
	if (n == 0) return 0;
	if (!tawc_usercopy_works) return TAWC_EFAULT;
	if (tawc_usercopy_pipe)
		return pipe_write_guest(guest_dst, src, n);
	struct iovec liov = { .iov_base = (void *)src,    .iov_len = n };
	struct iovec riov = { .iov_base = guest_dst,      .iov_len = n };
	long rv = vm_rw(TAWC_SYS_process_vm_writev, &liov, &riov);
	if (rv < 0)        return TAWC_EFAULT;
	if ((size_t)rv != n) return TAWC_EFAULT;
	return 0;
}

long tawc_readv_from_guest(void *dst, const struct iovec *riov, int n)
{
	if (!dst || !riov || n <= 0) return TAWC_EFAULT;
	if (!tawc_usercopy_works) return TAWC_EFAULT;
	if (tawc_usercopy_pipe) {
		int p[2];
		if (TAWC_RAW(TAWC_SYS_pipe2, (long)p, O_CLOEXEC | O_NONBLOCK,
			     0, 0, 0, 0) < 0)
			return TAWC_EFAULT;
		unsigned char *d = (unsigned char *)dst;
		size_t total = 0;
		for (int i = 0; i < n; i++) {
			size_t len = riov[i].iov_len;
			if (len == 0) continue;
			long got = pipe_copy_range_from_guest(p, d + total,
							      riov[i].iov_base,
							      len);
			if (got <= 0) {
				(void)TAWC_RAW(TAWC_SYS_close, p[0], 0, 0, 0, 0, 0);
				(void)TAWC_RAW(TAWC_SYS_close, p[1], 0, 0, 0, 0, 0);
				return total > 0 ? (long)total : TAWC_EFAULT;
			}
			total += (size_t)got;
			if ((size_t)got < len) break;
		}
		(void)TAWC_RAW(TAWC_SYS_close, p[0], 0, 0, 0, 0, 0);
		(void)TAWC_RAW(TAWC_SYS_close, p[1], 0, 0, 0, 0, 0);
		return (long)total;
	}
	size_t total = 0;
	for (int i = 0; i < n; i++) total += riov[i].iov_len;
	struct iovec liov = { .iov_base = dst, .iov_len = total };
	long rv = TAWC_RAW(TAWC_SYS_process_vm_readv, self_task(),
			   (long)&liov, 1, (long)riov, n, 0);
	if (rv == TAWC_ESRCH)
		rv = TAWC_RAW(TAWC_SYS_process_vm_readv, current_task_id(),
			      (long)&liov, 1, (long)riov, n, 0);
	return rv;
}
