// Standalone workers only. The model root is relative to a controlled
// working directory. Keep these functions out of the Android app process.
#undef _FORTIFY_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <limits.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static const char *local_path(const char *p, char buf[PATH_MAX]) {
    const char *root = "/system/etc/AlgSwift", *to = "./models";
    if (strncmp(p, root, strlen(root))) {
        root = "/sdcard/AlgSwift";
#ifdef QPH_DK_STREAM
        // No file-backed vendor logs for live sensor input. /dev/null is
        // never a directory. A child path fails even in writable test trees.
        to = "/dev/null/qph-no-logs";
#else
        to = "./logs";
#endif
        if (strncmp(p, root, strlen(root))) return p;
    }
    const char *suffix = p + strlen(root);
    if (*suffix && *suffix != '/') return p;
    if (strstr(suffix, "/..")) _Exit(41);
    int n = snprintf(buf, PATH_MAX, "%s%s", to, suffix);
    if (n < 0 || n >= PATH_MAX) _Exit(42);
    return buf;
}

#define LOCAL(name) \
    char buf[PATH_MAX]; \
    const char *path = local_path(p, buf); \
    __typeof__(&name) next = (__typeof__(&name))dlsym(RTLD_NEXT, #name); \
    if (!next) _Exit(43)

int access(const char *p, int m) { LOCAL(access); return next(path, m); }
int lstat(const char *p, struct stat *s) { LOCAL(lstat); return next(path, s); }
int stat(const char *p, struct stat *s) { LOCAL(stat); return next(path, s); }
int mkdir(const char *p, mode_t m) { LOCAL(mkdir); return next(path, m); }
FILE *fopen(const char *p, const char *m) { LOCAL(fopen); return next(path, m); }
DIR *opendir(const char *p) { LOCAL(opendir); return next(path); }
int __open_2(const char *p, int f) { LOCAL(open); return next(path, f); }
int open(const char *p, int flags, ...) {
    LOCAL(open);
    if (!(flags & O_CREAT) && (flags & O_TMPFILE) != O_TMPFILE) return next(path, flags);
    va_list args;
    va_start(args, flags);
    mode_t mode = va_arg(args, mode_t);
    va_end(args);
    return next(path, flags, mode);
}
