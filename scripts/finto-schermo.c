/*
 * Uno schermo finto per le misure dei fotogrammi, solo Linux: in
 * LD_PRELOAD la consegna di un fotogramma (glXSwapBuffers) aspetta il prossimo
 * ritorno verticale di uno schermo a DEER_SCHERMO_HZ (60), come fa Direct3D con
 * la sincronia verticale. Xvfb non ne ha uno. Con DEER_SCHERMO_CODA=n (1) fino a
 * n fotogrammi stanno in coda prima di aspettare.
 *
 *   gcc -shared -fPIC -O2 -o finto-schermo.so scripts/finto-schermo.c -ldl
 *
 * JavaFX deve disegnare con OpenGL: -Dprism.order=es2 -Dprism.forceGPU=true.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <stdlib.h>
#include <time.h>

static long long now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000000000LL + t.tv_nsec;
}

static double setting(const char *name, double fallback) {
    const char *value = getenv(name);
    return value == NULL ? fallback : atof(value);
}

/* Stessa firma di OpenGL: modo, quanti vertici, tipo, indici. */
void glDrawElements(unsigned mode, int count, unsigned type, const void *indices) {
    static void (*draw)(unsigned, int, unsigned, const void *);
    static int empty;
    if (draw == NULL) {
        empty = setting("DEER_SCHERMO_VUOTO", 0) != 0;
        draw = (void (*)(unsigned, int, unsigned, const void *)) dlsym(dlopen("libGL.so.1", RTLD_LAZY),
                "glDrawElements");
    }
    if (!empty) {
        draw(mode, count, type, indices);
    }
}

void glXSwapBuffers(void *display, unsigned long drawable) {
    static double period;
    static long long queue, last;
    static void (*finish)(void);
    (void) display;
    (void) drawable;
    if (finish == NULL) {
        period = 1e9 / setting("DEER_SCHERMO_HZ", 60);
        queue = (long long) setting("DEER_SCHERMO_CODA", 1);
        finish = (void (*)(void)) dlsym(dlopen("libGL.so.1", RTLD_LAZY), "glFinish");
    }
    finish();
    /* Il primo ritorno verticale libero dopo i fotogrammi già in coda. */
    long long next = (long long) (now() / period) + 1;
    last = next > last ? next : last + 1;
    long long until = (long long) ((last - queue + 1) * period);
    struct timespec t = {until / 1000000000LL, until % 1000000000LL};
    while (now() < until) {
        clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &t, NULL);
    }
}
