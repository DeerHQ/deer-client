/*
 * File lenti per le misure del thread JavaFX, solo Linux: in LD_PRELOAD
 * aggiunge un'attesa a ogni open dei file il cui percorso contiene uno dei nomi
 * in DEER_SLOW (separati da virgole). L'attesa è DEER_SLOW_MS, di solito 1000.
 * Con DEER_SLOW_STAT aspetta anche il controllo che un file esista.
 *
 *   gcc -shared -fPIC -O2 -o slow-open.so scripts/slow-open.c -ldl
 */
#define _GNU_SOURCE
/* Con _FORTIFY_SOURCE le intestazioni definiscono già open: qui va ridefinita. */
#undef _FORTIFY_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdarg.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include <time.h>

static void delay(const char *path) {
    const char *names = getenv("DEER_SLOW");
    if (path == NULL || names == NULL) {
        return;
    }
    const char *file = strrchr(path, '/');
    file = file == NULL ? path : file + 1;
    while (*names != '\0') {
        size_t length = strcspn(names, ",");
        if (length > 0 && memmem(file, strlen(file), names, length) != NULL) {
            const char *value = getenv("DEER_SLOW_MS");
            long ms = value == NULL ? 1000 : atol(value);
            struct timespec left = {ms / 1000, (ms % 1000) * 1000000L};
            int saved = errno;
            while (nanosleep(&left, &left) != 0 && errno == EINTR) {
            }
            errno = saved;
            return;
        }
        names += length;
        if (*names == ',') {
            names++;
        }
    }
}

/* Cartelle nuove e rinomine: aspettano anche loro, solo con DEER_SLOW_STAT. */
#include <stdio.h>
#include <sys/types.h>

static void delay_change(const char *path) {
    if (getenv("DEER_SLOW_STAT") != NULL) {
        delay(path);
    }
}

int mkdir(const char *path, mode_t mode) {
    static int (*next)(const char *, mode_t);
    if (next == NULL) {
        next = (int (*)(const char *, mode_t)) dlsym(RTLD_NEXT, "mkdir");
    }
    delay_change(path);
    return next(path, mode);
}

int rename(const char *from, const char *to) {
    static int (*next)(const char *, const char *);
    if (next == NULL) {
        next = (int (*)(const char *, const char *)) dlsym(RTLD_NEXT, "rename");
    }
    delay_change(from);
    return next(from, to);
}

/* Il modo c'è solo quando l'open può creare il file. */
#define MODE(flags)                                        \
    mode_t mode = 0;                                       \
    if (((flags) & O_CREAT) || ((flags) & O_TMPFILE) == O_TMPFILE) { \
        va_list args;                                      \
        va_start(args, flags);                             \
        mode = va_arg(args, mode_t);                       \
        va_end(args);                                      \
    }

#define OPEN(name)                                                  \
    int name(const char *path, int flags, ...) {                    \
        static int (*next)(const char *, int, ...);                 \
        if (next == NULL) {                                         \
            next = (int (*)(const char *, int, ...)) dlsym(RTLD_NEXT, #name); \
        }                                                           \
        MODE(flags)                                                 \
        delay(path);                                                \
        return next(path, flags, mode);                             \
    }

#define OPENAT(name)                                                \
    int name(int dir, const char *path, int flags, ...) {           \
        static int (*next)(int, const char *, int, ...);            \
        if (next == NULL) {                                         \
            next = (int (*)(int, const char *, int, ...)) dlsym(RTLD_NEXT, #name); \
        }                                                           \
        MODE(flags)                                                 \
        delay(path);                                                \
        return next(dir, path, flags, mode);                        \
    }

OPEN(open)
OPEN(open64)
OPENAT(openat)
OPENAT(openat64)

/* La JVM controlla che un file esista con statx, fstatat64, stat64 o access: solo se chiesto. */
int statx(int dir, const char *path, int flags, unsigned int mask, struct statx *buffer) {
    static int (*next)(int, const char *, int, unsigned int, struct statx *);
    if (next == NULL) {
        next = (int (*)(int, const char *, int, unsigned int, struct statx *)) dlsym(RTLD_NEXT, "statx");
    }
    if (getenv("DEER_SLOW_STAT") != NULL) {
        delay(path);
    }
    return next(dir, path, flags, mask, buffer);
}

int fstatat64(int dir, const char *path, struct stat64 *buffer, int flags) {
    static int (*next)(int, const char *, struct stat64 *, int);
    if (next == NULL) {
        next = (int (*)(int, const char *, struct stat64 *, int)) dlsym(RTLD_NEXT, "fstatat64");
    }
    if (getenv("DEER_SLOW_STAT") != NULL) {
        delay(path);
    }
    return next(dir, path, buffer, flags);
}

int stat64(const char *path, struct stat64 *buffer) {
    static int (*next)(const char *, struct stat64 *);
    if (next == NULL) {
        next = (int (*)(const char *, struct stat64 *)) dlsym(RTLD_NEXT, "stat64");
    }
    if (getenv("DEER_SLOW_STAT") != NULL) {
        delay(path);
    }
    return next(path, buffer);
}

int access(const char *path, int mode) {
    static int (*next)(const char *, int);
    if (next == NULL) {
        next = (int (*)(const char *, int)) dlsym(RTLD_NEXT, "access");
    }
    if (getenv("DEER_SLOW_STAT") != NULL) {
        delay(path);
    }
    return next(path, mode);
}
