#ifndef KOZ_UTIL_H
#define KOZ_UTIL_H

#include "common.h"

/* Pin this process to one CPU: every kmalloc-2k free/reclaim must happen
 * on the same per-cpu slab. */
int  koz_pin(int cpu);

/* Fork a detached child that holds the armed uhid/spray descriptors
 * open forever, then return so the runner can exit. */
void koz_park(void);

#endif
