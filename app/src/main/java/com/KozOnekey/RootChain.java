package com.KozOnekey;

/**
 * CVE-2026-99491 real_cred 链路。
 *
 * <p>由本仓库 tools/kozchain 实现（设计参考 CVE-2026-99491 上游 PoC 与 6.18.21 端口）适配到 PMX110 /
 * ColorOS 17.0.2.301 / kernel {@code 6.18.21-android17-5-g5489049a8442-ab16881216-4k}。
 * 链路不读取 task_struct、不需要离线符号表：先在 uid=2000 的 shell 里伪造
 * cred（uid 0 + 全 caps + u:r:shell:s0），随后原地 exec 为 late-load，
 * 交给所选管理器自带的 libksud.so 加载其内置的 6.18 内核模块。</p>
 */
public enum RootChain {
    CVE_99491(0, "CVE-2026-99491 real_cred", "99491",
            "伪造 cred → setcon → 管理器 ksud late-load；免符号表，免离线 ko",
            new String[]{
                    "环境校验",
                    "部署载荷",
                    "内核提权",
                    "管理器激活",
                    "收尾验证"});

    public final int id;
    /** 日志显示名 */
    public final String displayName;
    /** 进度标题用的短名 */
    public final String shortName;
    /** 说明 */
    public final String description;
    /** UI 阶段名（数量决定 Root 页进度条行数，也约束引擎 stage 下标） */
    public final String[] stageNames;

    RootChain(int id, String displayName, String shortName, String description, String[] stageNames) {
        this.id = id;
        this.displayName = displayName;
        this.shortName = shortName;
        this.description = description;
        this.stageNames = stageNames;
    }

    public int stageCount() {
        return stageNames.length;
    }
}
