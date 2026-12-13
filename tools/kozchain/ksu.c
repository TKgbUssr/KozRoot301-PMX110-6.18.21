#define _GNU_SOURCE
#include <sys/utsname.h>
#include "ksu.h"

#include <dirent.h>
#include <sys/stat.h>
#include <sys/wait.h>

/* "6.18.21-android17-5-g..." -> "android17-6.18" */
int koz_ksu_kmi(char *out, size_t cap) {
    struct utsname u;
    const char *and;
    int andv = 0, maj = 0, min = 0;

    if (uname(&u) != 0)
        return -1;
    and = strstr(u.release, "-android");
    if (!and)
        return -1;
    andv = atoi(and + 8);
    if (sscanf(u.release, "%d.%d", &maj, &min) != 2 || maj <= 0)
        return -1;
    snprintf(out, cap, "android%d-%d.%d", andv, maj, min);
    return 0;
}

/* "6.18.21-android17-5-g..." -> "android17-6.18-kg5" (KMI generation). */
int koz_ksu_kmi_gen(char *out, size_t cap) {
    struct utsname u;
    const char *and, *q;
    int andv = 0, maj = 0, min = 0, gen = 0;

    if (uname(&u) != 0)
        return -1;
    and = strstr(u.release, "-android");
    if (!and)
        return -1;
    andv = atoi(and + 8);
    q = strchr(and + 8, '-');
    if (q)
        gen = atoi(q + 1);
    if (sscanf(u.release, "%d.%d", &maj, &min) != 2 || maj <= 0 || andv <= 0)
        return -1;
    if (gen > 0)
        snprintf(out, cap, "android%d-%d.%d-kg%d", andv, maj, min, gen);
    else
        snprintf(out, cap, "android%d-%d.%d", andv, maj, min);
    return 0;
}

/* pm path <pkg> -> .../base.apk; the native libs sit next to it in
 * <dir>/lib/arm64/. */
static int koz_ksu_apk_dir(const char *manager, char *dir, size_t dcap,
                           char *apk, size_t acap) {
    char cmd[512], res[1024];
    FILE *f;
    char *p, *nl, *sfx;
    size_t dl;

    snprintf(cmd, sizeof(cmd), "pm path '%s' 2>/dev/null", manager);
    f = popen(cmd, "r");
    if (!f)
        return -1;
    res[0] = 0;
    if (!fgets(res, sizeof(res), f)) {
        pclose(f);
        return -1;
    }
    pclose(f);
    p = strstr(res, "package:");
    if (!p)
        return -1;
    p += 8;
    nl = strchr(p, '\n');
    if (nl)
        *nl = 0;
    sfx = strstr(p, "/base.apk");
    if (!sfx)
        return -1;
    dl = (size_t)(sfx - p);
    if (dl >= dcap)
        dl = dcap - 1;
    memcpy(dir, p, dl);
    dir[dl] = 0;
    if (apk && acap)
        snprintf(apk, acap, "%s", p);
    return 0;
}

static int koz_lib_has_ksud(const char *path) {
    static const char needle[] = "extract-binary";
    char buf[1 << 16];
    size_t nl = sizeof(needle) - 1, keep = 0;
    int fd = open(path, O_RDONLY), hit = 0;

    if (fd < 0)
        return 0;
    for (;;) {
        ssize_t n = read(fd, buf + keep, sizeof(buf) - keep);
        size_t total;

        if (n <= 0)
            break;
        total = keep + (size_t)n;
        if (memmem(buf, total, needle, nl)) {
            hit = 1;
            break;
        }
        keep = total < nl - 1 ? total : nl - 1;
        memmove(buf, buf + total - keep, keep);
    }
    close(fd);
    return hit;
}

int koz_ksu_locate(const char *manager, char *lib, size_t lcap) {
    static const char *names[] = {
        "/lib/arm64/libksud.so", "/lib/arm64/libksud_lib.so",
        "/lib/arm64/libksud64.so", "/lib/arm64/libksu.so"
    };
    char dir[640], apk[640], path[900];
    struct stat st;

    if (koz_ksu_apk_dir(manager, dir, sizeof(dir), apk, sizeof(apk)) < 0)
        return -1;
    for (unsigned i = 0; i < sizeof(names) / sizeof(names[0]); i++) {
        snprintf(path, sizeof(path), "%s%s", dir, names[i]);
        if (access(path, X_OK) == 0 && stat(path, &st) == 0 &&
            st.st_size > 2000000) {
            snprintf(lib, lcap, "%s", path);
            return 0;
        }
    }
    {
        char ldir[700];
        DIR *d;

        snprintf(ldir, sizeof(ldir), "%s/lib/arm64", dir);
        d = opendir(ldir);
        if (d) {
            struct dirent *de;

            while ((de = readdir(d)) != NULL) {
                if (strncmp(de->d_name, "lib", 3) ||
                    !strstr(de->d_name, ".so"))
                    continue;
                snprintf(path, sizeof(path), "%s/%s", ldir, de->d_name);
                if (access(path, X_OK) != 0 || stat(path, &st) != 0 ||
                    st.st_size < 2000000)
                    continue;
                if (koz_lib_has_ksud(path)) {
                    snprintf(lib, lcap, "%s", path);
                    closedir(d);
                    return 0;
                }
            }
            closedir(d);
        }
    }
    /* Compressed inside the APK: stage a copy next to the workdir.  The
     * fixed names cover the KernelSU-family layout; the wildcard pass
     * covers managers that renamed libksud.so or ship it in arm64-v8a
     * only, and is filtered by the "extract-binary" needle so a random
     * big .so cannot win. */
    {
        static const char *ents[] = {
            "lib/arm64-v8a/libksud.so", "lib/arm64/libksud.so"
        };
        char stage[700];
        char cmd[1400];
        int ok = -1;

        for (unsigned i = 0; i < 2 && ok != 0; i++) {
            snprintf(stage, sizeof(stage), "/data/local/tmp/ksud.tmp");
            unlink(stage);
            snprintf(cmd, sizeof(cmd),
                     "unzip -p '%s' '%s' > '%s' 2>/dev/null; chmod 755 '%s' "
                     "2>/dev/null", apk, ents[i], stage, stage);
            if (system(cmd) != 0)
                continue;
            if (stat(stage, &st) == 0 && st.st_size > 100000) {
                snprintf(lib, lcap, "%s", stage);
                ok = 0;
            }
        }
        if (ok == 0)
            return 0;
        /* Android ships toybox unzip, which has -l/-p but not -Z; list
         * every entry and pick the .so paths out of the last column. */
        snprintf(cmd, sizeof(cmd), "unzip -l '%s' 2>/dev/null", apk);
        {
            FILE *zf = popen(cmd, "r");

            if (zf) {
                char ent[512];

                while (ok != 0 && fgets(ent, sizeof(ent), zf)) {
                    char *end = ent + strlen(ent);
                    char *tok;

                    while (end > ent && (end[-1] == '\n' || end[-1] == '\r' ||
                                         end[-1] == ' '))
                        end--;
                    *end = 0;
                    tok = strrchr(ent, ' ');
                    tok = tok ? tok + 1 : ent;
                    if (strncmp(tok, "lib/", 4) != 0 ||
                        strstr(tok, ".so") == NULL)
                        continue;
                    unlink(stage);
                    snprintf(cmd, sizeof(cmd),
                             "unzip -p '%s' '%s' > '%s' 2>/dev/null; "
                             "chmod 755 '%s' 2>/dev/null", apk, tok, stage,
                             stage);
                    if (system(cmd) != 0)
                        continue;
                    if (stat(stage, &st) != 0 || st.st_size < 1000000)
                        continue;
                    if (koz_lib_has_ksud(stage)) {
                        snprintf(lib, lcap, "%s", stage);
                        ok = 0;
                    }
                }
                pclose(zf);
            }
        }
        if (ok != 0)
            unlink(stage);
        return ok;
    }
}

/* Every manager package the app can select, plus the obfuscated aliases
 * seen in the wild.  Detection is "first one that really owns a libksud",
 * so an uninstalled choice falls back to whatever is on the device. */
static const char *koz_ksu_packages[] = {
    "me.weishu.kernelsu",
    "com.rifsxd.ksunext",
    "kqvdie.zeykvw.hpbcyd",
    "com.sukisu.ultra",
    "pewhkk.neduyw.pgwdfo",
    "com.sukisu.nova",
    "me.yuki.fina",
    "com.resukisu.resukisu",
    "org.rouyashiki.yukisu",
};

int koz_ksu_detect(const char *want, char *pkg, size_t pcap, char *lib,
                   size_t lcap) {
    if (want && *want) {
        if (koz_ksu_locate(want, lib, lcap) == 0) {
            snprintf(pkg, pcap, "%s", want);
            return 0;
        }
        /* 选中的管理器没找到可用的 libksud：一定要说清楚，否则会静默降级到
         * 其它已安装的管理器，用户看到的是"我选了 A 结果注册的是 B"。 */
        KOZ_LOG("[-] want %s: no usable libksud (pm path / libksud.so)", want);
    }
    for (unsigned i = 0; i < sizeof(koz_ksu_packages) / sizeof(koz_ksu_packages[0]);
         i++) {
        const char *p = koz_ksu_packages[i];

        if (want && *want && !strcmp(p, want))
            continue;
        if (koz_ksu_locate(p, lib, lcap) == 0) {
            KOZ_LOG("[!] fallback manager %s (want %s)", p,
                    want && *want ? want : "?");
            snprintf(pkg, pcap, "%s", p);
            return 0;
        }
    }
    return -1;
}

/* Module names used by the supported managers.  The official module is
 * `kernelsu`; the forks either keep it or rename it, so match a fixed
 * list first and fall back to the sysfs view. */
static const char *koz_ksu_module_names[] = {
    "kernelsu", "kernelsu_next", "ksunext", "sukisu", "ksu",
    "fina", "finasu", "resukisu", "bakasu", "yukisu",
};

int koz_ksu_module_live_named(char *name, size_t cap) {
    FILE *f = fopen("/proc/modules", "r");
    char line[512];

    if (f) {
        while (fgets(line, sizeof(line), f)) {
            char cur[64];

            if (sscanf(line, "%63s", cur) != 1)
                continue;
            for (unsigned i = 0;
                 i < sizeof(koz_ksu_module_names) / sizeof(koz_ksu_module_names[0]);
                 i++) {
                if (!strcmp(cur, koz_ksu_module_names[i])) {
                    if (name && cap)
                        snprintf(name, cap, "%s", cur);
                    fclose(f);
                    return 1;
                }
            }
        }
        fclose(f);
    }
    for (unsigned i = 0;
         i < sizeof(koz_ksu_module_names) / sizeof(koz_ksu_module_names[0]); i++) {
        char path[64];

        snprintf(path, sizeof(path), "/sys/module/%s",
                 koz_ksu_module_names[i]);
        if (access(path, F_OK) == 0) {
            if (name && cap)
                snprintf(name, cap, "%s", koz_ksu_module_names[i]);
            return 1;
        }
    }
    return 0;
}

int koz_ksu_module_live(void) {
    return koz_ksu_module_live_named(NULL, 0);
}
