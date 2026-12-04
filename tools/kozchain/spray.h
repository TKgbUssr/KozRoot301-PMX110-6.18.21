#ifndef KOZ_SPRAY_H
#define KOZ_SPRAY_H

#include "common.h"

int  koz_spray_setup(void);
int  koz_spray_put(long count, const void *buf, size_t len);
int  koz_spray_spread(long count, const void *buf, size_t len);
void koz_spray_drain(void);
void koz_spray_close(void);

#endif
