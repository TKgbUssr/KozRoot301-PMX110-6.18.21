#ifndef KOZ_PAIR_H
#define KOZ_PAIR_H

#include "common.h"

/* Create the touch+pad sibling pair and free the touch input_dev on this
 * CPU, leaving the pad's shared->touch_input dangling.  On success the
 * pad uhid fd is returned in *pad_out; the slot is free and must be
 * reclaimed by the caller's spray immediately (no syscalls in between). */
int koz_pair_uaf(int *pad_out);

#endif
