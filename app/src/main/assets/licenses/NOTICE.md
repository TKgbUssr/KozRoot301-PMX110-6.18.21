# NOTICE — 第三方组件与许可证说明

KozRoot 301（包名 `com.koz301`）自身代码随发布仓库以 **GPL-3.0** 发布。
本版本只保留一条提权链：**CVE-2026-99491 real_cred**；不包含旧 64560 / 98260 /
koz_defuse 链路，也**不随包分发**任何内核模块（ko）、ksud 或 root_stage 脚本。

本文件即随包声明（仓库内副本见根目录 `NOTICE`）；
许可证全文在 `app/src/main/assets/licenses/`（`Apache-2.0.txt`、`GPL-2.0.txt`、
`GPL-3.0.txt`）。

## 1. 随包分发的第三方内容

### 1.1 提权载荷 `kozchain` — GPL-2.0-only

- 文件：`app/src/main/assets/cve99491/kozchain`（aarch64 静态二进制）
- 源码：本仓库 `tools/kozchain/`（构建脚本同目录）
- 设计与目标参数来源：
  - **Yunnijian** — https://github.com/Yunnijian/CVE-2026-99491（`tools/realcred`，
    Copyright (C) 2026 Yunnijian，GPL-2.0-only）
  - **woshigenm** — https://github.com/woshigenm/CVE-2026-99491（上游 5.15 参考）
  - **FANXIAOCHAO** — exp.c 参考端口
- **PMX110 单独支持（特别致谢）**：感谢酷安用户 **@Evanchan丶** 提供
  uinput 载波触发、tracefs `kmem:kfree` 回收校验、`c_off_*` 六项 +2 对齐修正，
  以及 spray/oracle 几何参数。
- 许可证：**GPL-2.0-only**。`kozchain` 是独立可执行文件（独立进程），与
  App（GPL-3.0）之间属于聚合分发，不改变双方许可证。

> 旧版本的 `exp_caps` / `exp_real` 二进制与其源码已从本仓库移除（不再使用）。
> 需要上游原件时请从上面的地址获取。

### 1.2 无线调试内核库 `libadb.so` — Apache-2.0

- 文件：`app/src/main/jniLibs/arm64-v8a/libadb.so`、`app/src/main/jniLibs/armeabi-v7a/libadb.so`
- 来源：**HSSkyBoy 的 Shizuku v13.6.2 fork**（ADB 配对 `pairing_auth` /
  AES-128-GCM 实现）；上游 **Shizuku / RikkaApps** — https://github.com/RikkaApps/Shizuku
- 绑定类：`moe.shizuku.manager.adb.PairingContext`（JNI 类名与方法签名必须与
  `RegisterNatives` 一致，故保留原包名）
- 许可证：**Apache-2.0**，二进制未修改。

### 1.3 Shell 权限桥 `stellar-*.jar` — GPL-3.0

- 文件：`app/libs/stellar-api.jar`、`stellar-aidl.jar`、`stellar-provider.jar`、
  `stellar-shared.jar`（随包以编译产物形式引入，共约 81 KB）
- 来源：**Stellar / roro2239** — https://github.com/roro2239/Stellar
- 许可证：**GPL-3.0**；对应源码可从上述上游仓库获取。

### 1.4 随包内置的管理器安装包 — GPL-2.0 / GPL-3.0

`app/src/main/assets/managers/` 下随包六个**官方原样未修改**的管理器 APK，
仅用于设备上没有对应管理器时作为安装入口（复制到 `/data/local/tmp` 后交给
`pm install` / 系统安装器）：

| 文件 | 包名 | 版本 | 上游 | 许可证 |
|---|---|---|---|---|
| `manager-ksu.apk` | `me.weishu.kernelsu` | v3.3.1 (32680) | https://github.com/tiann/KernelSU | GPL-2.0 |
| `manager-ksunext.apk` | `com.rifsxd.ksunext` | v3.4.2 (33355) | https://github.com/KernelSU-Next/KernelSU-Next | GPL-3.0 |
| `manager-sukisu-nova.apk` | `com.sukisu.nova` | v3.0.0 (35000) | https://github.com/SukiSU-Nova/SukiSU-Nova | GPL-3.0 |
| `manager-fina.apk` | `me.yuki.fina` | v1.8.2 (33244) | https://github.com/LyraVoid/FinaSU | GPL-2.0 |
| `manager-baka.apk` | `com.resukisu.resukisu` | v4.2.0-rc3 (35171) | https://github.com/Baka-SU/BakaSU | 见上游 |
| `manager-yuki.apk` | `org.rouyashiki.yukisu` | v1.9.0 (10745) | https://github.com/Rouyashiki/YukiSU | 见上游 |

各 APK 版权归其作者，按各自许可证原样分发（我们只改了存放路径，未修改包内容）。
SukiSU 只内置 Nova 线；Ultra 线（`com.sukisu.ultra`）不再随包。

### 1.5 运行库（Maven 依赖，编译进 APK）

| 组件 | 上游 | 许可证 |
|---|---|---|
| AndroidX core / activity / lifecycle、Jetpack Compose、Material3、Material Icons | https://developer.android.com/jetpack | Apache-2.0 |
| Kotlin / kotlinx.coroutines | https://kotlinlang.org | Apache-2.0 |
| backdrop（AndroidLiquidGlass） | https://github.com/Kyant0/AndroidLiquidGlass | Apache-2.0 |
| Shizuku API / provider | https://github.com/RikkaApps/Shizuku | Apache-2.0 |
| Bouncy Castle（bcpkix / bcprov） | https://www.bouncycastle.org | MIT |
| HiddenApiBypass | https://github.com/LSPosed/AndroidHiddenApiBypass | Apache-2.0 |

### 1.6 UI 层（本项目自研）

- 文件：`app/src/main/java/com/KozOnekey/effects/`、`components/`、`theme/` 与
  `screens/`（主页 / 提权 / 日志 / 设置四个页面，以及全部玻璃控件）。
- 来源：本项目自行编写，随本项目以 **GPL-3.0** 发布，**不使用第三方 UI 模板**。
- 玻璃效果使用 1.5 中的 `io.github.kyant0:backdrop`（Apache-2.0）提供的背景采样、
  模糊与透镜能力绘制，控件本身均为本项目代码。

## 2. 运行期依赖（不随包分发）

这些组件由用户自行安装，本应用只在运行时调用其公开接口：

| 组件 | 包名 | 上游 | 许可证 |
|---|---|---|---|
| KernelSU | `me.weishu.kernelsu` | https://github.com/tiann/KernelSU | GPL-2.0 |
| KernelSU-Next | `com.rifsxd.ksunext` | https://github.com/KernelSU-Next/KernelSU-Next | GPL-3.0 |
| SukiSU-Ultra / Nova | `com.sukisu.ultra` / `com.sukisu.nova` | https://github.com/SukiSU-Ultra/SukiSU-Ultra | GPL-3.0 |
| FinaSU | `me.yuki.fina` | https://github.com/LyraVoid/FinaSU | GPL-2.0 |
| BakaSU / ReSukiSU | `com.resukisu.resukisu` | https://github.com/Resukisu/Resukisu | 见上游 |
| YukiSU | `org.rouyashiki.yukisu` | https://github.com/rouyashiki/YukiSU | 见上游 |
| Shizuku（本体） | `moe.shizuku.privileged.api` | https://github.com/RikkaApps/Shizuku | Apache-2.0 |
| Stellar（本体） | `roro.stellar.manager` | https://github.com/roro2239/Stellar | GPL-3.0 |

各管理器的内核模块、`libksud.so`、管理器 APK 的版权归其作者。
本应用在触发漏洞前会检查所选管理器的 `libksud` 是否带
`android17-6.18_kernelsu.ko`；不满足则中止，不触发任何内核操作。

## 3. 商标与免责

- “OnePlus”“OPPO”“ColorOS”“KernelSU”“Shizuku”“Stellar”等为其各自权利人商标，
  本应用与上述公司或项目无隶属或合作关系。
- 本工具仅供个人学习与技术研究使用，请勿用于商业用途或倒卖。
- 使用本工具可能造成设备不稳定、数据丢失或内核 panic，风险由使用者自行承担。
