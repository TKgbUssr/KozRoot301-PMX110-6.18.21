# KozRoot 301

OPPO Find X10 Pro Max（PMX110）的一键**临时 Root**工具（重启失效）。
提权链：CVE-2026-99491 real_cred。
作者：**Kozmiztar / kgb玉米**

![提权页](screenshots/root.png)

## 支持环境

适配时验证的环境：OPPO Find X10 Pro Max（PMX110）/ ColorOS 17.0.2.301 / Android 17（SDK 37）/
4K 页 / 内核 `6.18.21-android17-5-g5489049a8442-ab16881216-4k`。

运行前**实际强校验的只有四项**：

| 校验项 | 不满足时 |
|---|---|
| 内核串含 `6.18.21-android17`、`-4k`、`g5489049a8442` | stage 0 退出 |
| 页大小 = 4096 | stage 0 退出 |
| Shell 为 `uid=2000` | stage 0 退出 |
| `/dev/uhid` 可读写 + wacom 驱动存在 | stage 0 退出 |

**不做**系统版本（`ro.build.display.id` / ColorOS 版本）校验，也不校验机型名；系统版本只用于
适配说明与诊断信息。内核**构建号不同**（即使同分支同版本）会主动拒绝：结构体偏移按目标内核
BTF 固化，错位写内核会直接 panic，所以宁可拒绝也不冒险。

## 版本

`0.1.5d78`（versionCode **83**），包名 `com.koz301`。

## 功能

- 提权页：5 步进度 + 实时日志 + 管理器选择
- 六种管理器：KernelSU / KernelSU-Next / SukiSU-Nova / FinaSU / BakaSU(ReSukiSU) / YukiSU
  - 官方安装包全部随包内置（SukiSU 只带 Nova 线），设备上没有时自动安装
  - 实际使用哪个由链路在设备上探测（日志会写 `[!] manager X not usable; using Y`）
- Shell 通道：Shizuku / Stellar / 内置无线调试（自带 ADB 配对，可开机自动提权）
- 日志页：本地运行记录、复制、导出诊断（诊断包会带内核 BTF，方便适配新内核）
- 联网只用于检查更新：只读 GitHub Release 信息，不收集/上传任何数据；下载交给浏览器完成

## 安装

1. 从 Release 下载 `KozRoot301-v0.1.5d78.apk`，用 `SHA256SUMS.txt` 校验
2. 直接安装（同签名可覆盖升级）
3. 打开应用 →「提权」页 → 连上 Shell 通道 →「开始提权」

## 构建

需要 JDK 21、Android SDK Platform 37、Build-Tools 37。

```bash
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

发布签名凭据不随仓库分发。要签正式包时，在仓库根目录放一个 `keystore.properties`：

```properties
storeFile=keys/kozroot-release.jks
storePassword=******
keyAlias=kozroot
keyPassword=******
```

没有这个文件时只出未签名包（构建照样成功）。

重编载荷 `kozchain`（需要 NDK）：

```bash
tools/kozchain/build.sh
cp tools/kozchain/kozchain app/src/main/assets/cve99491/kozchain
```

## 致谢与许可

- 本项目自身代码：**GPL-3.0**（见 [`LICENSE`](LICENSE)）
- 载荷 `kozchain`：**GPL-2.0-only**（独立进程）。设计来源：Yunnijian（6.18.21 端口）、
  woshigenm（上游 5.15）、FANXIAOCHAO（参考端口）；PMX110 单独支持（uinput 载波、
  tracefs kmem oracle、`c_off_*` 对齐、spray/oracle 几何）由酷安 **@Evanchan丶** 提供
- 内置的管理器安装包：各上游官方原包，版权归各作者（GPL-2.0 / GPL-3.0）
- `libadb.so`：HSSkyBoy 的 Shizuku v13.6.2 fork（Apache-2.0）；
  Stellar 桥接库（GPL-3.0）；其余依赖见 [`NOTICE`](NOTICE)

## 免责声明

本工具仅供个人学习与技术研究使用，**禁止商用或倒卖**。
使用可能导致设备不稳定、数据丢失或内核 panic，风险由使用者自行承担。
