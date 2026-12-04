#ifndef KOZ_UINPUT_H
#define KOZ_UINPUT_H

#include "common.h"

/* /dev/uinput trigger: a userspace-owned input_dev that the kernel walks
 * exactly like a real device.  It exists only to carry the chain once its
 * ->grab field has been repointed at the anchor's fake input_handle; from
 * then on every chain write is a plain write(2) of one input_event pair. */
int  koz_uinput_create(unsigned axes[KOZ_ABS_AXES], unsigned *naxes);
int  koz_uinput_fd(void);
int  koz_uinput_send(unsigned type, unsigned code, int value);
void koz_uinput_close(void);

#endif
