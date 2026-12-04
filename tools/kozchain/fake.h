#ifndef KOZ_FAKE_H
#define KOZ_FAKE_H

#include "common.h"

/* Fake input_dev that only admits EV_SYN: the pad's switch report is
 * dropped and input_sync()'s SYN_REPORT stores an all-zero input_value
 * at `target`. */
void koz_fake_direct(void *buf, size_t len, unsigned long long target);

/* Reclaimed touch input_dev that starts the grab -> handle chain. */
void koz_fake_grab(void *buf, size_t len, unsigned long long base);

/* Anchor input_buf contents: fake input_handle H, fake input_handler P,
 * fake input_dev D and the pre-filled input_value E.  `target` is where
 * the store lands (EV_ABS: the 4-byte absinfo field), `vals_target` where
 * D->vals points (EV_ABS parks its own appended record off-target), and
 * `abs_code` the EV_ABS axis the carrier fired. */
void koz_fake_anchor_ex(void *buf, size_t len, unsigned long long base,
                        unsigned long long slide, unsigned long long target,
                        unsigned long long vals_target, unsigned etype,
                        unsigned ecode, int evalue, unsigned abs_code);
void koz_fake_anchor(void *buf, size_t len, unsigned long long base,
                     unsigned long long slide, unsigned long long target,
                     unsigned etype, unsigned ecode, int evalue);

/* Forged cred template carried in the anchor payload. */
void koz_fake_idblob_set(const void *blob);

#endif
