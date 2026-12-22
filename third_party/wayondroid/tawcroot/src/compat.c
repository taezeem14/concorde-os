/* Android 9 (API 28) / older-kernel compatibility layer for tawcroot.
 *
 * Android 9's Zygote arm64 seccomp filter omits process_vm_readv/writev,
 * memfd_create, renameat2, statx, unshare, and robust_list, causing SIGSYS
 * (or -ENOSYS inside our handler). This TU detects legacy seccomp via the
 * `<store>/legacy_seccomp` sentinel written by rootless_prep and provides
 * async-signal-safe fallbacks backed by unlinked files under `<store>/memfd_tmp`.
 */

#include <stddef.h>
#include <stdint.h>
#include <sys/stat.h>

#include "errno_neg.h"
#include "fdtab.h"
#include "io.h"
#include "raw_sys.h"
#include "stack_budget.h"
#include "sysnr.h"
#include "tawc_uapi.h"

int tawc_legacy_seccomp = 0;
int tawc_no_statx       = 0;
int tawcroot_tmp_dirfd  = -1;

static unsigned long g_memfd_seq = 0;

static long tmpfile_memfd_fallback(unsigned int flags)
{
	if (tawcroot_tmp_dirfd < 0)
		return TAWC_ENOSYS;

	int oflags = O_RDWR | O_CREAT | O_EXCL |
		     ((flags & 1U /* MFD_CLOEXEC */) ? O_CLOEXEC : 0);
	long pid = tawc_getpid();
	long tid = TAWC_RAW(TAWC_SYS_gettid, 0, 0, 0, 0, 0, 0);

	for (int attempt = 0; attempt < 8; attempt++) {
		unsigned long seq = __atomic_add_fetch(&g_memfd_seq, 1,
						       __ATOMIC_RELAXED);
		char name[64];
		size_t pos = 0;
		(void)tawc_str_append(name, sizeof name, &pos, "m");
		(void)tawc_str_append_dec(name, sizeof name, &pos, pid);
		(void)tawc_str_append(name, sizeof name, &pos, "_");
		(void)tawc_str_append_dec(name, sizeof name, &pos, tid);
		(void)tawc_str_append(name, sizeof name, &pos, "_");
		(void)tawc_str_append_dec(name, sizeof name, &pos, (long)seq);

		long fd = tawc_openat(tawcroot_tmp_dirfd, name, oflags, 0600);
		if (fd >= 0) {
			(void)TAWC_RAW(TAWC_SYS_unlinkat, tawcroot_tmp_dirfd,
				       (long)name, 0, 0, 0, 0);
			/* Tag with SHM_FILE_TAG (01600) so tawcroot_shm_seal_fcntl()
			 * emulates F_ADD_SEALS / F_GET_SEALS across processes.
			 * Linux memfd_create without MFD_ALLOW_SEALING (0x2)
			 * starts with F_SEAL_SEAL (0x1). */
			unsigned int init_seals = (flags & 2U) ? 0U : 1U;
			(void)TAWC_RAW(TAWC_SYS_fchmod, fd,
				       (long)(01600U | init_seals), 0, 0, 0, 0);
			return fd;
		}
		if (fd != TAWC_EEXIST)
			return fd;
	}
	return TAWC_EEXIST;
}

long tawc_memfd_create(const char *name, unsigned int flags)
{
	if (!tawc_legacy_seccomp) {
		long fd = TAWC_RAW(TAWC_SYS_memfd_create, (long)name,
				   flags, 0, 0, 0, 0);
		if (fd != TAWC_ENOSYS)
			return fd;
	}
	return tmpfile_memfd_fallback(flags);
}

long tawc_renameat2_safe(int ofd, const char *o, int nfd, const char *n,
			 unsigned int flags)
{
	if (!tawc_legacy_seccomp) {
		long rv = TAWC_RAW(TAWC_SYS_renameat2, ofd, (long)o,
				   nfd, (long)n, flags, 0);
		if (rv != TAWC_ENOSYS)
			return rv;
	}
	if (flags == 0) {
		return TAWC_RAW(TAWC_SYS_renameat, ofd, (long)o,
				nfd, (long)n, 0, 0);
	}
	if (flags == RENAME_NOREPLACE) {
		struct stat st;
		if (TAWC_RAW(TAWC_SYS_fstatat, nfd, (long)n, (long)&st,
			     AT_SYMLINK_NOFOLLOW, 0, 0) == 0)
			return TAWC_EEXIST;
		return TAWC_RAW(TAWC_SYS_renameat, ofd, (long)o,
				nfd, (long)n, 0, 0);
	}
	return TAWC_EINVAL;
}

/* Init-only below: runs on tawcroot's own full-size stack, never inside
 * a guest thread's SIGSYS handler. */
TAWCROOT_FRAME_CAP_EXEMPT

struct tawc_utsname {
	char sysname[65];
	char nodename[65];
	char release[65];
	char version[65];
	char machine[65];
	char domainname[65];
};

static int kernel_lacks_statx(void)
{
	struct tawc_utsname uts;
	long rv = TAWC_RAW(TAWC_SYS_uname, (long)&uts, 0, 0, 0, 0, 0);
	if (rv < 0) return 0;

	const char *p = uts.release;
	long major = 0, minor = 0;
	while (*p >= '0' && *p <= '9') {
		major = major * 10 + (*p - '0');
		p++;
	}
	if (*p == '.') {
		p++;
		while (*p >= '0' && *p <= '9') {
			minor = minor * 10 + (*p - '0');
			p++;
		}
	}
	if (major > 0 && (major < 4 || (major == 4 && minor < 11)))
		return 1;
	return 0;
}

void tawc_compat_init(const char *store_host_path)
{
	if (kernel_lacks_statx())
		tawc_no_statx = 1;

	if (!store_host_path || !store_host_path[0])
		return;

	char buf[4096];
	size_t pos = 0;
	if (tawc_str_append(buf, sizeof buf, &pos, store_host_path) == 0 &&
	    tawc_str_append(buf, sizeof buf, &pos, "/legacy_seccomp") == 0) {
		if (TAWC_RAW(TAWC_SYS_faccessat, AT_FDCWD, (long)buf, 0, 0, 0, 0) == 0) {
			tawc_legacy_seccomp = 1;
			tawc_no_statx = 1;
		}
	}

	pos = 0;
	if (tawc_str_append(buf, sizeof buf, &pos, store_host_path) == 0 &&
	    tawc_str_append(buf, sizeof buf, &pos, "/memfd_tmp") == 0) {
		(void)TAWC_RAW(TAWC_SYS_mkdirat, AT_FDCWD, (long)buf, 0700, 0, 0, 0);
		long fd = tawc_openat(AT_FDCWD, buf,
				      O_PATH | O_DIRECTORY | O_CLOEXEC, 0);
		if (fd >= 0) {
			long resv = tawcroot_fd_reserve((int)fd);
			if (resv >= 0) {
				tawcroot_tmp_dirfd = (int)resv;
			} else {
				tawc_close((int)fd);
			}
		}
	}
}
