#include "uinput.h"

#include <linux/uinput.h>
#include <sys/ioctl.h>

static int g_uin_fd = -1;

/* Create the carrier device.  EV_PWR is the 8-byte value carrier,
 * EV_ABS the 4-byte one, EV_SYN only makes the uinput flush pass the
 * SYN_REPORT record on.  Only axes the kernel accepts are recorded;
 * uinput_create_device() refuses the whole device below 8 of them
 * because the chain rotates axes to dodge the absinfo no-op filter. */
int koz_uinput_create(unsigned axes[KOZ_ABS_AXES], unsigned *naxes) {
    struct uinput_setup us;
    int fd;
    unsigned c, n = 0;

    if (g_uin_fd >= 0)
        return g_uin_fd;
    fd = open("/dev/uinput", O_RDWR | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0)
        return -1;
    if (ioctl(fd, UI_SET_EVBIT, EV_PWR) < 0 ||
        ioctl(fd, UI_SET_EVBIT, EV_ABS) < 0 ||
        ioctl(fd, UI_SET_EVBIT, EV_SYN) < 0) {
        close(fd);
        return -1;
    }
    for (c = 0; c < KOZ_ABS_AXES; c++)
        if (ioctl(fd, UI_SET_ABSBIT, c) == 0)
            axes[n++] = c;
    if (n < 8) {
        close(fd);
        return -1;
    }
    memset(&us, 0, sizeof(us));
    us.id.bustype = BUS_VIRTUAL;
    us.id.vendor = KOZ_UIDEV_VENDOR;
    us.id.product = KOZ_UIDEV_PRODUCT;
    us.id.version = 0;
    snprintf((char *)us.name, sizeof(us.name), "%s", KOZ_UIDEV_NAME);
    if (ioctl(fd, UI_DEV_SETUP, &us) < 0 || ioctl(fd, UI_DEV_CREATE) < 0) {
        close(fd);
        return -1;
    }
    usleep(50000);
    g_uin_fd = fd;
    if (naxes)
        *naxes = n;
    return fd;
}

int koz_uinput_fd(void) {
    return g_uin_fd;
}

/* One event plus the SYN_REPORT that makes the input core flush it into
 * ->grab->handle_events().  uinput drops an EV_ABS event equal to its own
 * absinfo value; the caller primes the axis in that case. */
int koz_uinput_send(unsigned type, unsigned code, int value) {
    struct input_event ev[2];

    if (g_uin_fd < 0)
        return -1;
    memset(ev, 0, sizeof(ev));
    ev[0].type = (unsigned short)type;
    ev[0].code = (unsigned short)code;
    ev[0].value = value;
    ev[1].type = EV_SYN;
    ev[1].code = SYN_REPORT;
    ev[1].value = 0;
    return write(g_uin_fd, ev, sizeof(ev)) == (ssize_t)sizeof(ev) ? 0 : -1;
}

void koz_uinput_close(void) {
    if (g_uin_fd >= 0)
        close(g_uin_fd);
    g_uin_fd = -1;
}
