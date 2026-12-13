#ifndef KOZ_KSU_H
#define KOZ_KSU_H

#include "common.h"

#define KOZ_KSU_MANAGER "me.weishu.kernelsu"

int koz_ksu_kmi(char *out, size_t cap);
/* Generation-qualified KMI: "android17-6.18-kg5" on kernels whose banner
 * carries "-android17-5-".  Newer managers only ship those names. */
int koz_ksu_kmi_gen(char *out, size_t cap);
int koz_ksu_locate(const char *manager, char *lib, size_t lcap);

/* Resolve the manager that actually owns a usable libksud: `want` first,
 * then every known manager package (official KernelSU, KernelSU-Next,
 * SukiSU-Ultra/Nova, FinaSU, BakaSU/ReSukiSU, YukiSU and their obfuscated
 * aliases).  On success `pkg` receives the installed package name, which
 * is what late-load's --package-name must carry. */
int koz_ksu_detect(const char *want, char *pkg, size_t pcap, char *lib,
                   size_t lcap);

/* 1 once any supported KSU module is Live in /proc/modules (or visible
 * under /sys/module), 0 otherwise.  The _named variant also reports which
 * module matched, which tells the manager forks apart in the log. */
int koz_ksu_module_live(void);
int koz_ksu_module_live_named(char *name, size_t cap);

#endif
