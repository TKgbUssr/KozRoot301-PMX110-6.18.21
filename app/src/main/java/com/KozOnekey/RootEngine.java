package com.KozOnekey;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import androidx.core.content.FileProvider;
import com.KozOnekey.KozApplication;
import com.KozOnekey.Prefs;
import com.KozOnekey.RootChain;
import com.KozOnekey.RootManager;
import com.KozOnekey.Shell;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class RootEngine {
    public static final int RESIDUE_CONTINUE = 0;
    public static final int RESIDUE_CANCEL = 1;
    public static final int RESIDUE_REBOOT = 2;
    public static final String WORK = "/data/local/tmp/cve99491";
    private static final String PUBLIC_LOG_DIR = "/sdcard/Download/KozRoot";
    private static final String PUBLIC_EXP_LOG = "/sdcard/Download/KozRoot/last_exp.log";
    private static final String WORK_EXP_LOG = "/data/local/tmp/cve99491/last_exp.log";
    private static final String ASSET_EXP = "cve99491/exp_caps";
    private static final String EXP_NAME = "exp_caps";
    private static final String ASSET_CHAIN = "cve99491/kozchain";
    private static final String CHAIN_NAME = "kozchain";
    private static final boolean CHAIN_PROBE = true;
    private static final String ASSET_PROFILE = "cve99491/profile.json";
    private static final String TARGET_RELEASE = "6.18.21-android17-5-g5489049a8442-ab16881216-4k";
    private static final String KMI_MARKER = "android17-6.18_kernelsu.ko";
    private static final int STAGE_ENV = 0;
    private static final int STAGE_DEPLOY = 1;
    private static final int STAGE_EXPLOIT = 2;
    private static final int STAGE_MANAGER = 3;
    private static final int STAGE_VERIFY = 4;
    private final Context ctx;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder logBuf = new StringBuilder();
    private final Object residueLock = new Object();
    private volatile boolean running;
    private volatile boolean parkedBlocked;
    private volatile RootManager manager = RootManager.KERNELSU_NEXT;
    private volatile String managerVersion = "";
    private volatile String managerPkg = "";
    private volatile boolean headless;
    private volatile long runStartedAt;
    private volatile int residueDecision = 1;
    private volatile boolean awaitingResidue;

    public RootEngine(Context context, Listener listener) {
        this.ctx = context.getApplicationContext();
        this.listener = listener;
    }

    public boolean isRunning() {
        return this.running;
    }

    public String getLog() {
        synchronized (this.logBuf) {
            return this.logBuf.toString();
        }
    }

    public RootManager getManager() {
        return this.manager;
    }

    public RootChain getChain() {
        return RootChain.CVE_99491;
    }

    public String getManagerPkg() {
        return this.managerPkg;
    }

    public String getManagerVersion() {
        return this.managerVersion;
    }

    public void decideResidue(int decision) {
        synchronized (this.residueLock) {
            this.residueDecision = decision;
            this.awaitingResidue = false;
            this.residueLock.notifyAll();
        }
    }

    public boolean start() {
        return this.start(RootManager.selected(this.ctx), "", false);
    }

    public boolean start(RootManager mgr) {
        return this.start(mgr, "", false);
    }

    public boolean start(RootManager mgr, String versionOverride, boolean headless) {
        if (this.running) {
            return false;
        }
        this.manager = mgr == null ? RootManager.KERNELSU_NEXT : mgr;
        this.managerVersion = versionOverride != null && !versionOverride.isEmpty() ? versionOverride : new Prefs(this.ctx).getManagerVersion(this.manager);
        this.managerPkg = "";
        this.headless = headless;
        this.running = true;
        this.parkedBlocked = false;
        this.runStartedAt = System.currentTimeMillis();
        synchronized (this.logBuf) {
            this.logBuf.setLength(0);
        }
        Thread t = new Thread(this::runFlow, "kozroot-99491");
        t.start();
        return true;
    }

    private void runFlow() {
        this.ui.post(() -> {
            this.listener.onState(true);
            this.listener.onStagesReset();
            this.listener.onStagePlan(this.getChain().stageNames);
            this.listener.onStatus(1, "\u8fd0\u884c\u4e2d");
        });
        boolean ok = false;
        try {
            ok = this.doFlow();
        }
        catch (Throwable t) {
            this.log("\u2717 \u5f02\u5e38: " + t);
        }
        finally {
            long seconds = Math.max(0L, (System.currentTimeMillis() - this.runStartedAt) / 1000L);
            if (ok) {
                this.ui.post(() -> this.listener.onStatus(2, "\u63d0\u6743\u6210\u529f"));
            }
            boolean finalOk = ok;
            String log = this.getLog();
            if (this.headless) {
                this.clearAutoArmed();
            }
            this.ui.post(() -> {
                this.running = false;
                this.listener.onState(false);
                this.listener.onFinished(finalOk, log, seconds);
                if (this.parkedBlocked) {
                    this.listener.onResidueWarning(1, 0);
                }
            });
        }
    }

    private boolean doFlow() {
        this.log("KozRoot " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ") \u00b7 CVE-2026-99491 \u00b7 " + this.getChain().displayName);
        this.log("\u76ee\u6807\u5185\u6838: " + TARGET_RELEASE);
        this.log("\u7ba1\u7406\u5668: " + this.manager.getTitleForVersion(this.managerVersion) + " " + this.managerVersion);
        this.log("\u94fe\u8def: kozchain\uff08uinput \u8f7d\u6ce2 + \u4f2a\u9020 cred + \u7ba1\u7406\u5668 late-load\uff09");
        this.beginStage(0, "\u6821\u9a8c\u8bbe\u5907\u4e0e Shell \u73af\u5883");
        if (!Shell.ready()) {
            this.failStage(0);
            this.log("\u2717 Shell \u672a\u8fde\u63a5\uff1a\u8bf7\u5148\u8fde\u63a5 Shizuku / Stellar / \u5185\u7f6e\u65e0\u7ebf\u8c03\u8bd5");
            return false;
        }
        String bridge = Shell.getPreferredBridgeName();
        String prevExp = Shell.execTimeout("cat /sdcard/Download/KozRoot/last_exp.log 2>/dev/null; echo; cat /data/local/tmp/cve99491/last_exp.log 2>/dev/null", 30).trim();
        if (!prevExp.isEmpty()) {
            this.log("\u2014\u2014 \u4e0a\u6b21 exp \u5b9e\u65f6\u65e5\u5fd7\uff08\u5185\u6838\u9636\u6bb5\u4e2d\u65ad\u524d\uff09 \u2014\u2014");
            this.logBlock(prevExp);
            this.log("\u2014\u2014 \u4e0a\u6b21 exp \u65e5\u5fd7\u7ed3\u675f \u2014\u2014");
        }
        String seCtx = Shell.execTimeout("cat /proc/self/attr/current 2>/dev/null", 10).trim();
        String id = Shell.execTimeout("id 2>&1", 10).trim();
        String kernel = Shell.execTimeout("uname -r 2>&1", 10).trim();
        String page = Shell.execTimeout("getconf PAGE_SIZE 2>/dev/null", 10).trim();
        String uhid = Shell.execTimeout("if [ -r /dev/uhid ] && [ -w /dev/uhid ]; then echo ok; else echo no; fi", 10).trim();
        String wacom = Shell.execTimeout("test -d /sys/bus/hid/drivers/wacom && echo ok || echo no", 10).trim();
        this.log("Shell: " + bridge);
        this.log("SELinux ctx: " + seCtx);
        this.log("uid: " + id);
        this.log("kernel: " + kernel);
        this.log("page: " + page);
        this.log("uhid: " + uhid + " \u00b7 wacom: " + wacom);
        if (!id.contains("uid=2000")) {
            this.failStage(0);
            this.log("\u2717 \u9700\u8981 uid=2000 \u7684 shell\uff0c\u5f53\u524d: " + id);
            return false;
        }
        boolean sameBranch = kernel.contains("6.18.21-android17") && kernel.contains("-4k");
        if (!sameBranch || !kernel.contains("g5489049a8442")) {
            this.failStage(0);
            if (sameBranch) {
                this.log("\u26a0 \u5185\u6838\u5206\u652f\u76f8\u540c\uff0c\u4f46\u6784\u5efa\u53f7\u4e0d\u540c\uff1a");
                this.log("  \u672c\u673a    : " + kernel);
                this.log("  \u9002\u914d\u7684 : " + TARGET_RELEASE);
                this.log("  \u7ed3\u6784\u4f53\u504f\u79fb\u6309\u9002\u914d\u5185\u6838\u7684 BTF \u56fa\u5b9a\uff0c\u6784\u5efa\u53f7\u4e0d\u540c\u5c31\u4e0d\u80fd");
                this.log("  \u5047\u8bbe\u4e00\u81f4\uff08\u9519\u4f4d\u5199\u5185\u6838 = \u76f4\u63a5 panic\uff09\uff0c\u6240\u4ee5\u8fd9\u91cc\u4e3b\u52a8\u62e6\u4e0b\u6765\u3002");
                this.log("  \u9700\u8981\u9002\u914d\uff1a\u53bb\u300c\u65e5\u5fd7\u300d\u9875\u70b9\u300c\u5bfc\u51fa\u8bca\u65ad\u300d\uff0c");
                this.log("  \u8bca\u65ad\u5305\u4f1a\u4e00\u5e76\u5e26\u4e0a vmlinux.btf \u4e0e kernel.txt\uff0c\u53d1\u7ed9\u4f5c\u8005\u5373\u53ef\u3002");
            } else {
                this.log("\u2717 \u5185\u6838\u4e0d\u5339\u914d\uff0c\u672c\u7248\u672c\u4ec5\u9002\u914d " + TARGET_RELEASE);
                this.log("  \u5f53\u524d: " + kernel);
            }
            return false;
        }
        if (!"4096".equals(page)) {
            this.failStage(0);
            this.log("\u2717 \u9875\u5927\u5c0f\u4e0d\u662f 4096\uff0c\u5f53\u524d: " + page);
            return false;
        }
        if (!"ok".equals(uhid) || !"ok".equals(wacom)) {
            this.failStage(0);
            this.log("\u2717 \u8f93\u5165\u5b50\u7cfb\u7edf\u4e0d\u5b8c\u6574\uff08/dev/uhid \u6216 wacom \u9a71\u52a8\u7f3a\u5931\uff09");
            return false;
        }
        String boot = Shell.execTimeout("cat /proc/sys/kernel/random/boot_id 2>/dev/null", 10).trim();
        this.log("boot_id: " + boot);
        if (this.hasFiredThisBoot(boot)) {
            this.failStage(0);
            this.log("\u2717 \u672c boot \u5df2\u7ecf\u6267\u884c\u8fc7\u4e00\u6b21 99491 \u89e6\u53d1\uff1b\u540c\u4e00 boot \u91cd\u590d\u89e6\u53d1\u53ef\u80fd panic\u3002");
            this.log("  \u8bf7\u91cd\u542f\u624b\u673a\u540e\u518d\u8bd5\u3002");
            this.parkedBlocked = true;
            return false;
        }
        this.endStage(0);
        this.log("\u2713 \u73af\u5883\u6821\u9a8c\u901a\u8fc7");
        this.beginStage(1, "\u90e8\u7f72\u94fe\u8def\u63a2\u9488");
        /* The workdir has to exist before anything (including the manager
         * installer fallback) can write into it. */
        Shell.execTimeout("mkdir -p /data/local/tmp/cve99491 && chmod 755 /data/local/tmp/cve99491", 15);
        if (!this.ensureManagerInstalled()) {
            /* Not fatal: kozchain probes every installed manager itself and
             * falls back to whichever one really owns a libksud.  A cloned
             * (MultiApp) instance cannot see the primary user's packages, so
             * hard-failing here used to block a perfectly runnable chain. */
            this.managerPkg = this.manager.getBearerPackage(this.managerVersion);
            this.log("\u26a0 \u672a\u68c0\u6d4b\u5230\u6240\u9009\u7ba1\u7406\u5668\uff0c\u94fe\u8def\u4f1a\u81ea\u884c\u63a2\u6d4b\u5b9e\u9645\u5b89\u88c5\u7684\u7ba1\u7406\u5668");
        }
        this.log("\u7ba1\u7406\u5668\u5305: " + this.managerPkg);
        long chainLen = this.copyAsset(ASSET_CHAIN, "/data/local/tmp/cve99491/kozchain");
        if (chainLen <= 0L) {
            this.failStage(1);
            this.log("\u2717 \u5199\u5165\u94fe\u8def\u63a2\u9488\u5931\u8d25");
            return false;
        }
        Shell.execTimeout("chmod 755 /data/local/tmp/cve99491/kozchain", 10);
        /* The manager APK is only deployed by ensureManagerInstalled(); the
         * payload never reads it.  Re-copying 13 MB here on every run only
         * slowed stage 1 down. */
        String chainSize = Shell.execTimeout("stat -c %s /data/local/tmp/cve99491/kozchain 2>/dev/null", 10).trim();
        if (!String.valueOf(chainLen).equals(chainSize)) {
            this.failStage(1);
            this.log("\u2717 \u94fe\u8def\u63a2\u9488\u5927\u5c0f\u6821\u9a8c\u5931\u8d25 " + chainSize + "/" + chainLen);
            return false;
        }
        String wantSha = this.assetSha256(ASSET_CHAIN);
        String gotSha = Shell.execTimeout("sha256sum /data/local/tmp/cve99491/kozchain 2>/dev/null | cut -d' ' -f1", 30).trim().toLowerCase();
        this.log("\u90e8\u7f72\u94fe\u8def " + chainSize + " B sha256=" + (gotSha.isEmpty() ? "?" : gotSha));
        if (wantSha == null || !wantSha.equals(gotSha)) {
            this.failStage(1);
            this.log("\u2717 \u94fe\u8def\u63a2\u9488 SHA-256 \u6821\u9a8c\u5931\u8d25 " + gotSha + "/" + wantSha);
            return false;
        }
        this.endStage(1);
        this.beginStage(2, "\u8fd0\u884c\u63d0\u6743\u94fe\uff08uinput \u8f7d\u6ce2 + \u4f2a\u9020 cred\uff09");
        Shell.execTimeout("printf '%s' " + Shell.shellQuote(boot) + " > " + WORK + "/exp.bootid 2>/dev/null", 10);
        Shell.execTimeout("rm -f /data/local/tmp/cve99491/last_exp.log", 10);
        String chainCmd = "cd /data/local/tmp/cve99491 && ./kozchain chain " + Shell.shellQuote(this.managerPkg) + " > /data/local/tmp/cve99491/last_exp.log 2>&1; echo __EXIT:$?";
        this.log("\u8fd0\u884c\u63a2\u9488 ...\uff08\u5931\u8d25\u540e\u5fc5\u987b\u91cd\u542f\u624d\u80fd\u518d\u8bd5\uff09");
        /* The exit marker is the completion signal, not the stream EOF: the
         * payload parks a child on purpose (its devices must stay alive), and a
         * held-open transport must never leave the UI on this stage. */
        String chainRaw = Shell.execTimeout(chainCmd, 300, "__EXIT:");
        String chainOut = Shell.execTimeout("cat /data/local/tmp/cve99491/last_exp.log 2>/dev/null", 30);
        if (!chainOut.trim().isEmpty()) {
            this.logBlock(chainOut);
        } else {
            this.logBlock(chainRaw);
        }
        int chainRc = RootEngine.parseExit(chainRaw);
        if (chainRc != 0) {
            /* Never call a good boot red on the exit code alone: the transport
             * can lose it while the root is already live.  The two probes are
             * independent of the payload's own report. */
            String liveName = this.waitModuleLiveName(12000L);
            boolean suOk = liveName.isEmpty() && this.waitSu(10000L);
            if (!liveName.isEmpty() || suOk) {
                this.log("\u26a0 \u94fe\u8def\u9000\u51fa\u7801 " + chainRc + "\uff0c\u4f46 root \u5df2\u751f\u6548\uff1a"
                        + (liveName.isEmpty() ? "su=uid0" : liveName + " \u6a21\u5757\u5df2\u52a0\u8f7d"));
                this.log("  \u6309\u6210\u529f\u7ee7\u7eed\u6536\u5c3e\uff1b\u672c\u6b21 SELinux / \u6536\u5c3e\u6b65\u9aa4\u53ef\u80fd\u672a\u5b8c\u6574\u6267\u884c");
            } else {
                this.failStage(2);
                this.log("\u2717 \u63d0\u6743\u94fe\u9000\u51fa\u7801 " + chainRc + "\uff080=\u6210\u529f\uff09");
                return false;
            }
        }
        this.endStage(2);
        this.log("\u2713 \u63d0\u6743\u94fe\u5b8c\u6210");

        /* Stage 3: the payload only exits 0 when the manager's module went
         * live, so this is bookkeeping plus the boot marker.  The marker is
         * what Shell.RootProbe / the QS tile / boot auto-root read back as
         * "<boot_id>|<manager id>|<pkg>|<version>". */
        this.beginStage(3, "\u6fc0\u6d3b\u7ba1\u7406\u5668");
        this.resolveUsedManager(chainOut.trim().isEmpty() ? chainRaw : chainOut);
        this.log("\u7ba1\u7406\u5668\u5305: " + this.managerPkg);
        this.writeRootMarker(boot);
        this.endStage(3);

        /* Stage 4: verify independently of the payload's own report.  Both
         * probes are advisory on their own; the run is only downgraded when
         * neither sees root (see below). */
        this.beginStage(4, "\u6536\u5c3e\u9a8c\u8bc1");
        String modName = this.waitModuleLiveName(10000L);
        this.log((modName.isEmpty() ? "\u2717 " : "\u2713 ") + "\u5185\u6838\u6a21\u5757: "
                + (modName.isEmpty() ? "\u672a\u68c0\u6d4b\u5230"
                        : modName + " \u5df2\u52a0\u8f7d"));
        boolean suOk = this.waitSu(8000L);
        this.log((suOk ? "\u2713 " : "\u26a0 ") + "su: "
                + (suOk ? "uid=0 \u53ef\u7528"
                        : "\u5c1a\u672a\u6388\u6743\uff08\u53ef\u5728\u7ba1\u7406\u5668\u91cc\u7ed9 shell \u6388\u6743\uff09"));
        /* Only a run where neither independent probe sees root is a failure:
         * a fork with an unexpected module name can still be proven by su,
         * and a manager that wants a manual su grant must not turn a good
         * boot into a red "失败". */
        if (modName.isEmpty() && !suOk) {
            this.failStage(4);
            this.log("\u2717 \u65e2\u6ca1\u770b\u5230\u5185\u6838\u6a21\u5757\uff0csu \u4e5f\u4e0d\u53ef\u7528\uff1a\u6309\u5931\u8d25\u5904\u7406");
            return false;
        }
        this.endStage(4);
        return true;
    }

    /** Pull the manager package the payload really used out of its [prep] line.
     *  The chain probes every installed manager, so the app-side selection is
     *  only a hint; the marker, the UI and "open manager" must all follow the
     *  package that actually got late-loaded. */
    private void resolveUsedManager(String text) {
        if (text == null) {
            return;
        }
        for (String line : text.split("\n")) {
            int at = line.indexOf("[prep]");
            if (at < 0) {
                continue;
            }
            int i = line.indexOf("manager=", at);
            if (i < 0) {
                continue;
            }
            String rest = line.substring(i + 8).trim();
            int end = 0;
            while (end < rest.length()
                    && " \t\r\n,;)".indexOf(rest.charAt(end)) < 0) {
                ++end;
            }
            String pkg = rest.substring(0, end);
            RootManager m = RootManager.fromPackage(pkg);
            if (m == null) {
                continue;
            }
            this.manager = m;
            this.managerPkg = pkg;
            String ver = RootManager.versionForPackage(pkg);
            if (ver != null && !ver.isEmpty()) {
                this.managerVersion = ver;
            }
            this.log("\u7ba1\u7406\u5668: " + m.getTitleForVersion(this.managerVersion)
                    + " " + this.managerVersion + " (" + pkg + ")");
            return;
        }
    }

    private boolean preflightManagerKo(String ksudPath, String kernel) {
        String koRel;
        String koPath = "/data/local/tmp/cve99491/manager.ko";
        String ex = Shell.execTimeout("rm -f " + koPath + " 2>/dev/null; " + Shell.shellQuote(ksudPath) + " debug extract-binary android17-6.18_kernelsu.ko " + koPath + " 2>&1; echo __EXIT:$?", 90);
        this.logBlock(ex);
        String exists = Shell.execTimeout("test -s " + koPath + " && echo yes || echo no", 10).trim();
        if (!"yes".equals(exists)) {
            this.log("\u26a0 \u65e0\u6cd5\u4ece\u7ba1\u7406\u5668\u63d0\u53d6\u5185\u7f6e KO \u505a\u9884\u68c0\uff08\u7ee7\u7eed\u4f7f\u7528 KMI \u5b57\u7b26\u4e32\u68c0\u67e5\uff09");
            return true;
        }
        String modinfo = Shell.execTimeout("tr '\\0' '\\n' < " + koPath + " | grep -E '^(name|vermagic|depends|srcversion|intree)=' | head -20", 30);
        this.logBlock(modinfo);
        String koVer = "";
        String koName = "";
        String koDepends = "";
        for (String line : modinfo.split("\n")) {
            String s = line.trim();
            if (s.startsWith("vermagic=")) {
                koVer = s.substring(9).trim();
                continue;
            }
            if (s.startsWith("name=")) {
                koName = s.substring(5).trim();
                continue;
            }
            if (!s.startsWith("depends=")) continue;
            koDepends = s.substring(8).trim();
        }
        koRel = koVer.isEmpty() ? "" : koVer.split("\\s+")[0];
        if (!koRel.isEmpty()) {
            this.log("KO vermagic: " + koRel);
            if (!koRel.startsWith("6.18.")) {
                this.log("\u2717 KO vermagic \u4e0d\u662f 6.18.x\uff08" + koRel + "\uff09");
                return false;
            }
            if (!koRel.equals(kernel)) {
                this.log("\u26a0 KO vermagic release \u4e0e uname -r \u4e0d\u5b8c\u5168\u4e00\u81f4\uff1a");
                this.log("  KO=" + koRel);
                this.log("  kernel=" + kernel);
                this.log("  \u7ba1\u7406\u5668 late-load \u4f1a\u6309\u5185\u6838\u8981\u6c42\u66ff\u6362 vermagic\uff1b\u82e5\u968f\u540e\u52a0\u8f7d\u5931\u8d25\uff0c\u8bf7\u6362\u7ba1\u7406\u5668\u7248\u672c\u3002");
            }
        } else {
            this.log("\u26a0 KO .modinfo \u672a\u8bfb\u5230 vermagic\uff08\u53ef\u80fd\u88ab\u538b\u7f29/\u6df7\u6dc6\uff09\uff0c\u7ee7\u7eed");
        }
        if (!koName.isEmpty() && !"kernelsu".equals(koName)) {
            this.log("\u26a0 KO name=" + koName + "\uff0c\u9884\u671f kernelsu\uff1b\u7ee7\u7eed\u7531\u7ba1\u7406\u5668\u5904\u7406");
        }
        if (!koDepends.isEmpty() && !"none".equals(koDepends)) {
            this.log("\u26a0 KO depends=" + koDepends + "\uff1b\u82e5\u76ee\u6807\u5185\u6838\u7f3a\u5c11\u8fd9\u4e9b\u6a21\u5757\uff0c\u52a0\u8f7d\u4f1a\u5931\u8d25\uff08\u901a\u5e38\u4e0d\u4f1a panic\uff09");
        }
        return true;
    }

    private boolean ensureManagerInstalled() {
        String pkg = RootManager.installedPackage(this.ctx, this.manager, this.managerVersion);
        int wantCode = this.manager.getBundledVersionCode();
        int haveCode = pkg == null ? 0 : RootManager.installedVersionCode(this.ctx, pkg);
        boolean needUpgrade = pkg != null && wantCode > 0 && haveCode > 0 && haveCode < wantCode;
        if (pkg != null && !needUpgrade) {
            this.managerPkg = pkg;
            this.cleanupInstallerApk();
            return true;
        }
        String asset = this.manager.getManagerAsset(this.managerVersion);
        if (asset == null) {
            this.log("\u2717 \u672a\u5b89\u88c5 " + this.manager.getTitleForVersion(this.managerVersion) + " \u7ba1\u7406\u5668\uff0c\u4e14\u672c\u5e94\u7528\u672a\u5185\u7f6e\u5176\u5b89\u88c5\u5305\u3002");
            this.log("  \u8bf7\u5148\u4ece\u5b98\u65b9\u6e20\u9053\u5b89\u88c5\u7ba1\u7406\u5668\uff0c\u518d\u56de\u6765\u63d0\u6743\u3002");
            return false;
        }
        if (needUpgrade) {
            this.log("\u5df2\u5b89\u88c5 " + this.manager.getTitleForVersion(this.managerVersion)
                    + "\uff08versionCode " + haveCode + "\uff09\uff0c\u4f4e\u4e8e\u5185\u7f6e\u7248\u672c "
                    + wantCode + "\uff0c\u51c6\u5907\u5347\u7ea7 ...");
        } else {
            this.log("\u672a\u68c0\u6d4b\u5230\u7ba1\u7406\u5668\uff0c\u51c6\u5907\u5b89\u88c5\u5185\u7f6e\u7684 " + this.manager.getTitleForVersion(this.managerVersion) + " ...");
        }
        long len = this.copyAsset(asset, "/data/local/tmp/cve99491/manager-install.apk");
        if (len <= 0L) {
            this.log("\u2717 \u5199\u5165\u7ba1\u7406\u5668\u5b89\u88c5\u5305\u5931\u8d25");
            return false;
        }
        Shell.execTimeout("chmod 644 /data/local/tmp/cve99491/manager-install.apk", 10);
        String target = this.manager.getBearerPackage(this.managerVersion);
        if (RootManager.isPackageInstalled(this.ctx, target)) {
            this.log("\u5df2\u5b89\u88c5\u540c\u5305\u540d\u7ba1\u7406\u5668\uff0c\u5c1d\u8bd5\u9759\u9ed8\u66f4\u65b0 ...");
            String res = Shell.execTimeout("pm install -r -d /data/local/tmp/cve99491/manager-install.apk 2>&1", 180);
            this.logBlock(res);
        } else {
            if (!KozApplication.isUiForeground()) {
                this.log("\u2717 \u7ba1\u7406\u5668\u672a\u5b89\u88c5\uff1b\u5f53\u524d\u4e0d\u5728\u524d\u53f0\uff0c\u65e0\u6cd5\u62c9\u8d77\u7cfb\u7edf\u5b89\u88c5\u5668\u3002");
                this.log("  \u8bf7\u6253\u5f00 KozRoot \u540e\u91cd\u8bd5\uff0c\u6216\u5148\u624b\u52a8\u5b89\u88c5\u7ba1\u7406\u5668\u3002");
                return false;
            }
            this.log("\u5168\u65b0\u5b89\u88c5\u9700\u8981\u7cfb\u7edf\u5b89\u88c5\u5668\u786e\u8ba4\uff0c\u6b63\u5728\u6253\u5f00\u5b89\u88c5\u5668 ...");
            if (!this.launchInstaller(asset, "manager-install.apk")) {
                this.log("\u2717 \u65e0\u6cd5\u6253\u5f00\u7cfb\u7edf\u5b89\u88c5\u5668");
                return false;
            }
            this.log("\u8bf7\u5728\u5b89\u88c5\u5668\u4e2d\u70b9\u300c\u5b89\u88c5\u300d\uff0c\u5b8c\u6210\u540e\u4f1a\u81ea\u52a8\u7ee7\u7eed\uff08\u6700\u591a\u7b49\u5f85 180 \u79d2\uff09...");
        }
        long deadline = System.currentTimeMillis() + 180000L;
        while (System.currentTimeMillis() < deadline) {
            pkg = RootManager.installedPackage(this.ctx, this.manager, this.managerVersion);
            if (pkg != null) {
                int now = RootManager.installedVersionCode(this.ctx, pkg);
                if (wantCode <= 0 || now <= 0 || now >= wantCode) {
                    this.managerPkg = pkg;
                    this.cleanupInstallerApk();
                    return true;
                }
            }
            RootEngine.sleep(700L);
        }
        pkg = RootManager.installedPackage(this.ctx, this.manager, this.managerVersion);
        int nowCode = pkg == null ? 0 : RootManager.installedVersionCode(this.ctx, pkg);
        if (pkg != null && (wantCode <= 0 || nowCode <= 0 || nowCode >= wantCode)) {
            this.managerPkg = pkg;
            this.cleanupInstallerApk();
            return true;
        }
        if (needUpgrade && pkg != null) {
            /* 升级失败但旧版仍可用：继续用旧版，别让整次提权因为升级失败而失败。 */
            this.log("\u26a0 \u7ba1\u7406\u5668\u5347\u7ea7\u672a\u751f\u6548\uff08\u4ecd\u662f versionCode " + nowCode + "\uff09\uff0c\u5148\u7528\u5df2\u5b89\u88c5\u7248\u672c\u7ee7\u7eed");
            this.managerPkg = pkg;
            this.cleanupInstallerApk();
            return true;
        }
        this.log("\u2717 \u7b49\u5f85\u7ba1\u7406\u5668\u5b89\u88c5\u8d85\u65f6");
        return false;
    }

    /** 管理器装好后删掉 /data/local/tmp 里的安装包副本（FinaSU 等约 30MB）。 */
    private void cleanupInstallerApk() {
        Shell.execTimeout("rm -f /data/local/tmp/cve99491/manager-install.apk 2>/dev/null", 10);
        /* 安装器缓存里的同一份 APK 也清掉，但只删 10 分钟前的，避免系统安装器还在读取。 */
        try {
            File cached = new File(this.ctx.getCacheDir(), "install_apks/manager-install.apk");
            if (cached.exists() && System.currentTimeMillis() - cached.lastModified() > 600_000L) {
                cached.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean launchInstaller(String asset, String name) {
        try {
            File dir = new File(this.ctx.getCacheDir(), "install_apks");
            if (!dir.exists() && !dir.mkdirs()) {
                return false;
            }
            File out = new File(dir, name);
            try (InputStream in = this.ctx.getAssets().open(asset);
                 FileOutputStream fos = new FileOutputStream(out);){
                int n;
                byte[] buf = new byte[65536];
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                }
            }
            Uri uri = FileProvider.getUriForFile((Context)this.ctx, (String)(this.ctx.getPackageName() + ".fileprovider"), (File)out);
            Intent intent = new Intent("android.intent.action.VIEW").setDataAndType(uri, "application/vnd.android.package-archive").addFlags(0x10000001);
            this.ctx.startActivity(intent);
            return true;
        }
        catch (Throwable t) {
            this.log("\u5b89\u88c5\u5668\u5f02\u5e38: " + t);
            return false;
        }
    }

    private long copyAsset(String asset, String dest) {
        long total = 0L;
        try (InputStream in = this.ctx.getAssets().open(asset);){
            int n;
            byte[] buf = new byte[65536];
            while ((n = in.read(buf)) > 0) {
                total += (long)n;
            }
        }
        catch (Throwable t) {
            this.log("\u8bfb\u53d6 " + asset + " \u5931\u8d25: " + t);
            return -1L;
        }
        if (total <= 0L) {
            return -1L;
        }
        try (InputStream again = this.ctx.getAssets().open(asset);){
            if (Shell.writeFile(dest, again)) return total;
            long l = -1L;
            return l;
        }
        catch (Throwable t) {
            this.log("\u5199\u5165 " + asset + " \u5931\u8d25: " + t);
            return -1L;
        }
    }

    private String assetSha256(String asset) {
        try (InputStream in = this.ctx.getAssets().open(asset)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Throwable t) {
            this.log("\u8bfb\u53d6 " + asset + " SHA-256 \u5931\u8d25: " + t);
            return null;
        }
    }

    private boolean hasFiredThisBoot(String boot) {
        if (boot == null || boot.isEmpty()) {
            return false;
        }
        String parked = Shell.execTimeout("cat /data/local/tmp/cve99491/PARKED 2>/dev/null", 10).trim();
        String fired = Shell.execTimeout("cat /data/local/tmp/cve99491/exp.bootid 2>/dev/null", 10).trim();
        return boot.equals(parked) || boot.equals(fired);
    }

    /** Same module-name list as the payload: the forks either keep the
     *  official `kernelsu` name or rename themselves, so a plain
     *  `/sys/module/kernelsu` check would call a successful SukiSU/FinaSU
     *  load "not loaded".  Returns the live module name, or "" when none. */
    private String waitModuleLiveName(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        String cmd = "for M in kernelsu kernelsu_next ksunext sukisu ksu fina finasu resukisu bakasu yukisu; do "
                + "if [ -d /sys/module/$M ]; then echo $M; exit 0; fi; done; "
                + "grep -qE '^(kernelsu|kernelsu_next|ksunext|sukisu|ksu|fina|finasu|resukisu|bakasu|yukisu)[[:space:]]' "
                + "/proc/modules 2>/dev/null && echo live || echo no";
        while (System.currentTimeMillis() < deadline) {
            String res = Shell.execTimeout(cmd, 10).trim();
            if (!res.isEmpty() && !"no".equals(res)) {
                return res;
            }
            RootEngine.sleep(500L);
        }
        return "";
    }

    private boolean waitModuleLive(long timeoutMs) {
        return !this.waitModuleLiveName(timeoutMs).isEmpty();
    }

    private boolean waitSu(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            String res = Shell.execTimeout("timeout 5 su -c id 2>&1", 10).trim();
            if (res.contains("uid=0")) {
                return true;
            }
            RootEngine.sleep(1200L);
        }
        return false;
    }

    /** Write the per-boot manager marker that Shell.RootProbe, the QS tile and
     *  boot auto-root read back: boot_id / manager id / pkg / version. */
    private boolean writeRootMarker(String boot) {
        if (boot == null || boot.isEmpty()) {
            return false;
        }
        String marker = boot + "\n" + this.manager.id + "\n" + this.managerPkg + "\n" + this.managerVersion + "\n";
        try {
            boolean ok = Shell.writeFile("/data/local/tmp/cve99491/manager_active",
                    new ByteArrayInputStream(marker.getBytes(StandardCharsets.UTF_8)));
            Shell.execTimeout("chmod 644 /data/local/tmp/cve99491/manager_active", 10);
            this.log((ok ? "\u2713 " : "\u26a0 ") + "\u5f00\u673a\u6807\u8bb0 manager_active: " + this.managerPkg);
            return ok;
        }
        catch (Throwable throwable) {
            this.log("\u26a0 \u5f00\u673a\u6807\u8bb0\u5199\u5165\u5931\u8d25: " + throwable);
            return false;
        }
    }

    private void writeAutoArmed(String boot) {
        if (boot == null || boot.isEmpty()) {
            return;
        }
        try {
            Shell.writeFile("/data/local/tmp/cve99491/auto_armed", new ByteArrayInputStream((boot + "\n").getBytes(StandardCharsets.UTF_8)));
            Shell.execTimeout("chmod 644 /data/local/tmp/cve99491/auto_armed", 10);
            this.log("\u81ea\u52a8\u63d0\u6743\u6807\u8bb0\u5df2\u5199\u5165\uff08\u9632\u91cd\u542f\u5faa\u73af\uff09");
        }
        catch (Throwable t) {
            this.log("\u26a0 \u81ea\u52a8\u63d0\u6743\u6807\u8bb0\u5199\u5165\u5931\u8d25: " + t);
        }
    }

    private void clearAutoArmed() {
        try {
            Shell.execTimeout("rm -f /data/local/tmp/cve99491/auto_armed 2>/dev/null", 10);
        }
        catch (Throwable throwable) {
            // best effort
        }
    }

    private void beginStage(int idx, String title) {
        this.log("\u2014\u2014 " + title + " \u2014\u2014");
        this.ui.post(() -> {
            this.listener.onStage(idx, 1, null);
            this.listener.onStatus(1, title);
        });
    }

    private void endStage(int idx) {
        this.ui.post(() -> this.listener.onStage(idx, 2, null));
    }

    private void failStage(int idx) {
        this.ui.post(() -> this.listener.onStage(idx, 3, null));
        this.ui.post(() -> this.listener.onStatus(3, "\u5931\u8d25"));
    }

    private void logBlock(String block) {
        if (block == null) {
            return;
        }
        for (String line : block.split("\n")) {
            String s;
            if (line == null || (s = line.trim()).isEmpty()) continue;
            this.log("  " + s);
        }
    }

    private static String afterMarker(String text, String marker) {
        int i = text.indexOf(marker);
        if (i < 0) {
            return null;
        }
        int start = i + marker.length();
        int end = text.indexOf(10, start);
        if (end < 0) {
            end = text.length();
        }
        return text.substring(start, end).trim();
    }

    private static int parseExit(String out) {
        int start;
        int end;
        if (out == null) {
            return -1;
        }
        int i = out.lastIndexOf("__EXIT:");
        if (i < 0) {
            return -1;
        }
        for (end = start = i + 7; end < out.length() && Character.isDigit(out.charAt(end)); ++end) {
        }
        try {
            return Integer.parseInt(out.substring(start, end));
        }
        catch (Throwable t) {
            return -1;
        }
    }

    private void log(String line) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String full = "[" + time + "] " + line;
        synchronized (this.logBuf) {
            this.logBuf.append(full).append('\n');
        }
        this.ui.post(() -> this.listener.onLog(full));
    }

    public static void sleepMs(long ms) {
        try {
            Thread.sleep(ms);
        }
        catch (InterruptedException interruptedException) {
            // best effort
        }
    }

    private static void sleep(long ms) {
        RootEngine.sleepMs(ms);
    }

    public static String[] readDeviceInfo() {
        String model = Shell.exec("getprop ro.product.model").trim();
        String kernel = Shell.exec("uname -r").trim();
        String rel = Shell.exec("getprop ro.build.version.release").trim();
        String sdk = Shell.exec("getprop ro.build.version.sdk").trim();
        String fp = Shell.exec("getprop ro.build.fingerprint").trim();
        String se = Shell.exec("getenforce").trim();
        return new String[]{model, kernel, rel, sdk, fp, se};
    }

    public static boolean managerInstalled(Context ctx, RootManager m) {
        return RootManager.installed(ctx, m);
    }

    /** UI 回调。全部为可选实现，引擎保证都在主线程派发。 */
    public interface Listener {
        void onLog(String line);

        void onStage(int index, int state, String extra);

        void onStagesReset();

        void onStatus(int level, String text);

        void onState(boolean running);

        void onFinished(boolean ok, String log, long seconds);

        void onStagePlan(String[] names);

        void onResidueWarning(int timerActive, int exploitCount);
    }
}
