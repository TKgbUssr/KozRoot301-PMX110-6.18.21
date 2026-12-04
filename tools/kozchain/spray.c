#define _GNU_SOURCE
#include "spray.h"

#include <sched.h>
#include <sys/socket.h>

static int koz_spray_fd[KOZ_SPRAY_PAIRS][2];
static int koz_spray_ready;

int koz_spray_setup(void) {
    int buf = 2 * 1024 * 1024;

    if (koz_spray_ready)
        return 0;
    for (int p = 0; p < KOZ_SPRAY_PAIRS; p++) {
        koz_spray_fd[p][0] = koz_spray_fd[p][1] = -1;
        if (socketpair(AF_UNIX, SOCK_STREAM, 0, koz_spray_fd[p]) < 0)
            return -1;
        for (int e = 0; e < 2; e++) {
            setsockopt(koz_spray_fd[p][e], SOL_SOCKET, SO_RCVBUF, &buf,
                       sizeof(buf));
            setsockopt(koz_spray_fd[p][e], SOL_SOCKET, SO_SNDBUF, &buf,
                       sizeof(buf));
        }
    }
    koz_spray_ready = 1;
    return 0;
}

/* Queue count skbs on this CPU; every skb head is a kmalloc-2k object
 * whose data starts at the object base. */
int koz_spray_put(long count, const void *buf, size_t len) {
    long sent = 0;

    if (!koz_spray_ready)
        return -1;
    while (sent < count) {
        int any = 0;

        for (int p = 0; p < KOZ_SPRAY_PAIRS && sent < count; p++) {
            if (koz_spray_fd[p][0] < 0)
                continue;
            any = 1;
            if (send(koz_spray_fd[p][0], buf, len, 0) < 0)
                return -1;
            sent++;
        }
        if (!any)
            break;
    }
    return sent == count ? 0 : -1;
}

int koz_spray_spread(long count, const void *buf, size_t len) {
    cpu_set_t saved, one;
    long per_cpu;
    int ncpu = 0;

    if (!koz_spray_ready)
        return -1;
    if (sched_getaffinity(0, sizeof(saved), &saved) < 0)
        return -1;
    for (int c = 0; c < 8; c++)
        if (CPU_ISSET(c, &saved))
            ncpu++;
    per_cpu = count / (ncpu ? ncpu : 1);
    for (int c = 0; c < 8; c++) {
        if (!CPU_ISSET(c, &saved))
            continue;
        CPU_ZERO(&one);
        CPU_SET(c, &one);
        sched_setaffinity(0, sizeof(one), &one);
        if (koz_spray_put(per_cpu, buf, len) < 0) {
            sched_setaffinity(0, sizeof(saved), &saved);
            return -1;
        }
    }
    sched_setaffinity(0, sizeof(saved), &saved);
    return 0;
}

void koz_spray_drain(void) {
    unsigned char tmp[65536];

    for (int p = 0; p < KOZ_SPRAY_PAIRS; p++) {
        if (koz_spray_fd[p][1] < 0)
            continue;
        for (;;) {
            ssize_t n = recv(koz_spray_fd[p][1], tmp, sizeof(tmp),
                             MSG_DONTWAIT);
            if (n <= 0)
                break;
        }
    }
}

void koz_spray_close(void) {
    for (int p = 0; p < KOZ_SPRAY_PAIRS; p++) {
        if (koz_spray_fd[p][0] >= 0)
            close(koz_spray_fd[p][0]);
        if (koz_spray_fd[p][1] >= 0)
            close(koz_spray_fd[p][1]);
        koz_spray_fd[p][0] = koz_spray_fd[p][1] = -1;
    }
    koz_spray_ready = 0;
}
