#ifndef KOZ_PMX110_UHID_H
#define KOZ_PMX110_UHID_H

#include "common.h"

#define KOZ_UHID_MAX_EVENT 4380
#define KOZ_UHID_MAX_DATA  4096

struct koz_uhid_event {
    uint32_t type;
    union {
        struct {
            uint16_t size;
            uint8_t data[KOZ_UHID_MAX_DATA];
        } input2;
        struct {
            char name[128];
            char phys[64];
            char uniq[64];
            uint16_t rd_size;
            uint16_t bus;
            uint32_t vendor;
            uint32_t product;
            uint32_t version;
            uint32_t country;
            uint8_t rd_data[KOZ_UHID_MAX_DATA];
        } create2;
        struct {
            uint32_t id;
            uint8_t rnum;
            uint8_t rtype;
        } get_report;
        struct {
            uint32_t id;
            uint16_t err;
            uint16_t size;
            uint8_t data[64];
        } get_report_reply;
        struct {
            uint32_t id;
            uint8_t rnum;
            uint8_t rtype;
        } set_report;
        struct {
            uint32_t id;
            uint16_t err;
        } set_report_reply;
    } u;
} __attribute__((packed));

int  koz_uhid_open(void);
int  koz_uhid_create_dev(int fd, const char *name, const char *phys,
                         uint16_t product, const uint8_t *rdesc,
                         uint16_t rd_size);
int  koz_uhid_create_touch(int fd);
int  koz_uhid_create_pad(int fd);
int  koz_uhid_input2(int fd, const void *report, uint16_t len);
int  koz_uhid_anchor_arm(int fd, const void *payload);
int  koz_uhid_pump(int fd);
int  koz_uhid_wait_start(int fd, long long deadline_ms);
int  koz_uhid_destroy(int fd);

#endif
