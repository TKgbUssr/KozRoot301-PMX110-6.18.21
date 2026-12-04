#include "uhid.h"
#include <sys/ioctl.h>
#include <linux/uhid.h>

#define KOZ_VID 0x056a
#define KOZ_PHYS "kozpair/31"

static const uint8_t koz_touch_rdesc[] = {
    0x05,0x0d,0x09,0x04,0xa1,0x01,0x85,0x01,
    0x05,0x0d,0x09,0x22,0xa1,0x00,
    0x09,0x42,0x15,0x00,0x25,0x01,0x75,0x01,0x95,0x01,0x81,0x02,
    0x09,0x32,0x15,0x00,0x25,0x01,0x75,0x01,0x95,0x01,0x81,0x02,
    0x05,0x01,0x09,0x30,0x16,0x01,0x00,0x26,0xff,0x7f,
    0x75,0x10,0x95,0x01,0x81,0x02,
    0x09,0x31,0x26,0xff,0x7f,0x75,0x10,0x95,0x01,0x81,0x02,
    0xc0,0x05,0x0d,0x09,0x39,0xa1,0x00,
    0x06,0x0d,0xff,0x0a,0x81,0x09,0x15,0x00,0x25,0x01,
    0x75,0x01,0x95,0x01,0x81,0x02,0xc0,0xc0
};

static const uint8_t koz_pad_rdesc[] = {
    0x05,0x0d,0x09,0x39,0xa1,0x01,0x85,0x02,
    0x05,0x0d,0x09,0x20,0xa1,0x02,
    0x05,0x0d,0x09,0x39,0xa1,0x00,
    0x06,0x0d,0xff,0x0a,0x86,0x09,0x15,0x00,0x25,0x01,
    0x75,0x01,0x95,0x01,0x81,0x02,
    0x06,0x0d,0xff,0x0a,0x54,0x04,0x15,0x00,0x25,0x01,
    0x75,0x01,0x95,0x01,0x81,0x02,0xc0,0xc0,0xc0
};

int koz_uhid_open(void) {
    return open("/dev/uhid", O_RDWR | O_CLOEXEC | O_NONBLOCK);
}

static int koz_uhid_create(int fd, const char *name, const char *phys,
                           uint16_t product, const uint8_t *rdesc,
                           uint16_t rd_size) {
    struct koz_uhid_event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = UHID_CREATE2;
    snprintf(ev.u.create2.name, sizeof(ev.u.create2.name), "%s", name);
    snprintf(ev.u.create2.phys, sizeof(ev.u.create2.phys), "%s", phys);
    snprintf(ev.u.create2.uniq, sizeof(ev.u.create2.uniq), "%s", name);
    ev.u.create2.rd_size = rd_size;
    ev.u.create2.bus = BUS_USB;   /* wacom_ids wants BUS_USB + HID_GROUP_WACOM */
    ev.u.create2.vendor = KOZ_VID;
    ev.u.create2.product = product;
    ev.u.create2.version = 0;
    ev.u.create2.country = 0;
    memcpy(ev.u.create2.rd_data, rdesc, rd_size);
    return write(fd, &ev, sizeof(ev)) < 0 ? -1 : 0;
}

int koz_uhid_create_dev(int fd, const char *name, const char *phys,
                        uint16_t product, const uint8_t *rdesc,
                        uint16_t rd_size) {
    return koz_uhid_create(fd, name, phys, product, rdesc, rd_size);
}

int koz_uhid_create_touch(int fd) {
    return koz_uhid_create(fd, "koz-pair-touch", KOZ_PHYS, 0x1101,
                           koz_touch_rdesc, sizeof(koz_touch_rdesc));
}

int koz_uhid_create_pad(int fd) {
    return koz_uhid_create(fd, "koz-pair-pad", KOZ_PHYS, 0x1102,
                           koz_pad_rdesc, sizeof(koz_pad_rdesc));
}

int koz_uhid_input2(int fd, const void *report, uint16_t len) {
    struct koz_uhid_event ev;
    if (len > KOZ_UHID_MAX_DATA) return -1;
    memset(&ev, 0, sizeof(ev));
    ev.type = UHID_INPUT2;
    ev.u.input2.size = len;
    memcpy(ev.u.input2.data, report, len);
    return write(fd, &ev, sizeof(ev)) < 0 ? -1 : 0;
}

/* Read and answer one queued uhid event.  Returns UHID_START when the
 * kernel reports the device as started, 0 when there was nothing (or a
 * request we answered), -1 on a read error. */
int koz_uhid_pump(int fd) {
    struct koz_uhid_event ev;
    ssize_t n = read(fd, &ev, sizeof(ev));

    if (n < 0) {
        if (errno == EAGAIN || errno == EWOULDBLOCK)
            return 0;
        return -1;
    }
    if (n == 0)
        return 0;
    if (ev.type == UHID_START)
        return UHID_START;
    if (ev.type == UHID_GET_REPORT) {
        struct koz_uhid_event rep;

        memset(&rep, 0, sizeof(rep));
        rep.type = UHID_GET_REPORT_REPLY;
        rep.u.get_report_reply.id = ev.u.get_report.id;
        rep.u.get_report_reply.err = 0;
        rep.u.get_report_reply.size = 0;
        (void)write(fd, &rep, sizeof(rep));
    } else if (ev.type == UHID_SET_REPORT) {
        struct koz_uhid_event rep;

        memset(&rep, 0, sizeof(rep));
        rep.type = UHID_SET_REPORT_REPLY;
        rep.u.set_report_reply.id = ev.u.set_report.id;
        rep.u.set_report_reply.err = 0;
        (void)write(fd, &rep, sizeof(rep));
    }
    return 0;
}

int koz_uhid_wait_start(int fd, long long deadline_ms) {
    while (koz_now_ms() < deadline_ms) {
        int r = koz_uhid_pump(fd);

        if (r == UHID_START)
            return 1;
        usleep(2000);
    }
    return 0;
}

/* Kernel uhid_dev_input2() hands ev->u.input2.data to hid_input_report().
 * The wacom handler indexes that array out of bounds, so the whole 4096
 * bytes must be user data; only the HID report length stays 6. */
int koz_uhid_anchor_arm(int fd, const void *payload) {
    struct koz_uhid_event ev;

    memset(&ev, 0, sizeof(ev));
    ev.type = UHID_INPUT2;
    ev.u.input2.size = 6;
    memcpy(ev.u.input2.data, payload, KOZ_UHID_MAX_DATA);
    ev.u.input2.data[0] = 0x01;   /* report id 1 */
    ev.u.input2.data[1] = 0x01;   /* InRange */
    return write(fd, &ev, sizeof(ev)) < 0 ? -1 : 0;
}

int koz_uhid_destroy(int fd) {
    struct koz_uhid_event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = UHID_DESTROY;
    return write(fd, &ev, sizeof(ev)) < 0 ? -1 : 0;
}
