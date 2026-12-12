package com.KozOnekey;

import android.content.Context;

/**
 * 支持的管理器。
 *
 * <p>v0.1.5 起只使用 CVE-2026-99491 real_cred 链路：exploit 伪造 uid=0 + 全 caps
 * 凭据后，把进程交给所选管理器自带的 {@code libksud.so late-load}，由管理器
 * 加载与自己匹配的内核模块。因此这里不再维护“每个管理器一套 ko/ksud/stage”
 * 的离线资产，也不再有旧内核 / koz_defuse 相关字段。</p>
 */
public enum RootManager {
    KERNELSU_NEXT(0, "KernelSU-Next", "com.rifsxd.ksunext",
            new String[]{"com.rifsxd.ksunext", "kqvdie.zeykvw.hpbcyd"}, "next",
            "managers/manager-ksunext.apk"),

    KERNELSU(1, "KernelSU", "me.weishu.kernelsu",
            new String[]{"me.weishu.kernelsu"}, "me.weishu.kernelsu",
            "managers/manager-ksu.apk"),

    SUKISU_ULTRA(2, "SukiSU-Nova", "com.sukisu.nova",
            new String[]{"com.sukisu.nova", "pewhkk.neduyw.pgwdfo"}, "sukisu_nova",
            "managers/manager-sukisu-nova.apk"),

    FINASU(3, "FinaSU", "me.yuki.fina",
            new String[]{"me.yuki.fina"}, "finasu",
            "managers/manager-fina.apk"),

    BAKASU(4, "BakaSU", "com.resukisu.resukisu",
            new String[]{"com.resukisu.resukisu"}, "bakasu",
            "managers/manager-baka.apk"),

    YUKISU(5, "YukiSU", "org.rouyashiki.yukisu",
            new String[]{"org.rouyashiki.yukisu"}, "yukisu",
            "managers/manager-yuki.apk");

    public static final String SUKISU_NOVA_VERSION = "v3.0.0";
    public static final String SUKISU_NOVA_PACKAGE = "com.sukisu.nova";

    public final int id;
    public final String displayName;
    /** 默认/内置 APK 的包名 */
    public final String bearerPackage;
    /** 该管理器常见的包名（含个别伪装包名） */
    public final String[] packages;
    /** exp --manager 的短名；官方 KernelSU 直接用包名 */
    public final String expShortName;
    /** 随包内置的管理器 APK 资产路径（没有则为 null） */
    public final String bundledAsset;

    RootManager(int id, String displayName, String bearerPackage, String[] packages,
                String expShortName, String bundledAsset) {
        this.id = id;
        this.displayName = displayName;
        this.bearerPackage = bearerPackage;
        this.packages = packages;
        this.expShortName = expShortName;
        this.bundledAsset = bundledAsset;
    }

    public static RootManager fromId(int id) {
        for (RootManager m : values()) {
            if (m.id == id) return m;
        }
        return KERNELSU_NEXT;
    }

    public static class VersionEntry {
        public final String versionCodeStr;
        public final String title;
        public final String subtitle;
        public final boolean isLatest;

        public VersionEntry(String versionCodeStr, String title, String subtitle, boolean isLatest) {
            this.versionCodeStr = versionCodeStr;
            this.title = title;
            this.subtitle = subtitle;
            this.isLatest = isLatest;
        }
    }

    public VersionEntry[] getVersions() {
        switch (this) {
            case KERNELSU:
                return new VersionEntry[]{
                        new VersionEntry("v3.3.1", "KernelSU", "官方版 · 内置 APK", true)
                };
            case SUKISU_ULTRA:
                return new VersionEntry[]{
                        new VersionEntry(SUKISU_NOVA_VERSION, "SukiSU-Nova",
                                "Nova 线 · com.sukisu.nova · 内置 APK", true)
                };
            case FINASU:
                return new VersionEntry[]{
                        new VersionEntry("v2.0.2", "FinaSU", "2.0 线 · 内置 APK", true)
                };
            case BAKASU:
                return new VersionEntry[]{
                        new VersionEntry("v4.2.0-rc3", "ReSukiSU / BakaSU", "4.2 rc3 · 内置 APK", true)
                };
            case YUKISU:
                return new VersionEntry[]{
                        new VersionEntry("v1.9.0", "YukiSU", "1.9 线 · 内置 APK", true)
                };
            case KERNELSU_NEXT:
            default:
                return new VersionEntry[]{
                        new VersionEntry("v3.4.2", "KernelSU-Next", "3.4.2 · 内置 APK", true)
                };
        }
    }

    public String getDefaultVersion() {
        VersionEntry[] vers = getVersions();
        return vers.length > 0 ? vers[0].versionCodeStr : displayName;
    }

    public String getTitleForVersion(String ver) {
        if (ver != null) {
            for (VersionEntry entry : getVersions()) {
                if (ver.equals(entry.versionCodeStr)) return entry.title;
            }
        }
        return displayName;
    }

    /** 按版本获取管理器主包名（SukiSU-Nova 与 Ultra 是两个包） */
    public String getBearerPackage(String version) {
        if (this == SUKISU_ULTRA && SUKISU_NOVA_VERSION.equals(version)) {
            return SUKISU_NOVA_PACKAGE;
        }
        return bearerPackage;
    }

    /** 按版本获取可识别的包名列表 */
    public String[] getPackagesForVersion(String version) {
        if (this == SUKISU_ULTRA && SUKISU_NOVA_VERSION.equals(version)) {
            return new String[]{SUKISU_NOVA_PACKAGE};
        }
        return packages;
    }

    /** 随包内置的管理器 APK；没有内置时返回 null */
    public String getManagerAsset(String version) {
        return bundledAsset;
    }

    /** 随包内置 APK 的 versionCode（用于判断设备上已装的版本是否落后；0 = 未知） */
    public int getBundledVersionCode() {
        switch (this) {
            case KERNELSU:
                return 32680;
            case KERNELSU_NEXT:
                return 33355;
            case SUKISU_ULTRA:
                return 35000;
            case FINASU:
                return 33394;
            case BAKASU:
                return 35171;
            case YUKISU:
                return 10745;
            default:
                return 0;
        }
    }

    public boolean hasBundledManager() {
        return bundledAsset != null && !bundledAsset.isEmpty();
    }

    /** 传给 exp 的 --manager 值 */
    public String getExpManagerArg(String version) {
        if (this == SUKISU_ULTRA && SUKISU_NOVA_VERSION.equals(version)) {
            return "sukisu_nova";
        }
        return expShortName;
    }

    public static RootManager selected(Context ctx) {
        try {
            return fromId(new Prefs(ctx).getRootManager());
        } catch (Throwable t) {
            return KERNELSU_NEXT;
        }
    }

    public static void setSelected(Context ctx, RootManager m) {
        try {
            new Prefs(ctx).setRootManager(m.id);
        } catch (Throwable ignored) {
        }
    }

    /** 上次提权成功使用的管理器；没有记录则返回 null */
    public static RootManager last(Context ctx) {
        try {
            int id = new Prefs(ctx).getLastManager();
            return id < 0 ? null : fromId(id);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void setLast(Context ctx, RootManager m) {
        try {
            new Prefs(ctx).setLastManager(m.id);
        } catch (Throwable ignored) {
        }
    }

    /** 当前实际生效的管理器：上次成功记录优先，其次“只装了一个”就推断它，最后退回选中项 */
    public static RootManager active(Context ctx) {
        RootManager last = last(ctx);
        if (last != null && installed(ctx, last)) return last;
        int count = 0;
        RootManager only = null;
        for (RootManager m : values()) {
            if (installed(ctx, m)) {
                count++;
                only = m;
            }
        }
        if (count == 1) return only;
        return selected(ctx);
    }

    public static String installedPackage(Context ctx, RootManager m) {
        // 跨版本线找：SukiSU-Nova 用 com.sukisu.nova，不在 m.packages 里。
        for (VersionEntry v : m.getVersions()) {
            for (String p : m.getPackagesForVersion(v.versionCodeStr)) {
                if (isPackageInstalled(ctx, p)) return p;
            }
        }
        return null;
    }

    /** 本机是否已安装该管理器的任一条版本线 */
    public static boolean anyInstalled(Context ctx, RootManager m) {
        return installedPackage(ctx, m) != null;
    }

    /** 按包名反查管理器（SukiSU-Nova / Ultra 同属 SUKISU_ULTRA）；未知返回 null */
    public static RootManager fromPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        for (RootManager m : values()) {
            for (VersionEntry v : m.getVersions()) {
                for (String p : m.getPackagesForVersion(v.versionCodeStr)) {
                    if (p.equals(pkg)) return m;
                }
            }
        }
        return null;
    }

    /** 按包名反查版本线字符串（用于把载荷实际使用的包名映射回版本）；未知返回 null */
    public static String versionForPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        for (RootManager m : values()) {
            for (VersionEntry v : m.getVersions()) {
                for (String p : m.getPackagesForVersion(v.versionCodeStr)) {
                    if (p.equals(pkg)) return v.versionCodeStr;
                }
            }
        }
        return null;
    }

    /** 版本感知：只识别该版本线对应的包名 */
    public static String installedPackage(Context ctx, RootManager m, String version) {
        for (String p : m.getPackagesForVersion(version)) {
            if (isPackageInstalled(ctx, p)) return p;
        }
        return null;
    }

    public static boolean installed(Context ctx, RootManager m) {
        return installedPackage(ctx, m) != null;
    }

    public static boolean isPackageInstalled(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int installedVersionCode(Context ctx, String pkg) {
        try {
            return (int) ctx.getPackageManager().getPackageInfo(pkg, 0).getLongVersionCode();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 所有已安装管理器包名（跨版本，用于运行结束统一关闭旧实例） */
    public static String[] installedPackages(Context ctx) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (RootManager m : values()) {
            for (VersionEntry v : m.getVersions()) {
                for (String p : m.getPackagesForVersion(v.versionCodeStr)) {
                    if (isPackageInstalled(ctx, p)) out.add(p);
                }
            }
        }
        return out.toArray(new String[0]);
    }
}
