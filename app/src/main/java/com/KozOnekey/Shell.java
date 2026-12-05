package com.KozOnekey;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;
import roro.stellar.Stellar;
import roro.stellar.StellarRemoteProcess;

/**
 * Unified Dual-Bridge wrapper supporting both Shizuku (including HSSkyBoy/Shizuku)
 * and Stellar shell bridges seamlessly without conflict.
 *
 * Both Shizuku and Stellar provide an adb-shell-equivalent (uid 2000) process spawner
 * to third-party apps after permission is granted.
 */
public final class Shell {

    private Shell() {}

    public static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";
    public static final String STELLAR_PKG = "roro.stellar.manager";

    public enum BridgeType {
        AUTO,
        SHIZUKU,
        STELLAR
    }

    public interface BuiltInBridgeProvider {
        boolean isPaired();
        boolean isReady();
        RemoteProcess spawnProcess(String[] argv, String[] envp, String dir);
        void onChannelError();
        boolean tryReconnect(long timeoutMs);
    }

    private static volatile BridgeType sUserBridgePreference = BridgeType.AUTO;
    private static volatile BuiltInBridgeProvider sBuiltIn;
    private static volatile boolean sPreferBuiltIn = false;
    private static volatile boolean sForceBuiltInSession = false;

    public static void setBuiltInBridgeProvider(BuiltInBridgeProvider provider) {
        sBuiltIn = provider;
    }

    public static void setPreferBuiltInBridge(boolean prefer) {
        sPreferBuiltIn = prefer;
        notifyStateChanged();
    }

    public static boolean getPreferBuiltInBridge() {
        return sPreferBuiltIn;
    }

    public static void setForceBuiltInSession(boolean force) {
        sForceBuiltInSession = force;
        notifyStateChanged();
    }

    public static boolean isBuiltInPaired() {
        return sBuiltIn != null && sBuiltIn.isPaired();
    }

    public static boolean isBuiltInReady() {
        return sBuiltIn != null && sBuiltIn.isReady();
    }

    public static void setUserBridgePreference(BridgeType type) {
        sUserBridgePreference = type == null ? BridgeType.AUTO : type;
    }

    public static BridgeType getUserBridgePreference() {
        return sUserBridgePreference;
    }

    public interface OnBridgeStateChangeListener {
        void onBridgeStateChanged();
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<OnBridgeStateChangeListener> STATE_LISTENERS = new CopyOnWriteArrayList<>();
    private static Context APP;

    private static volatile boolean sInitialized = false;
    private static java.lang.reflect.Method sShizukuNewProcessMethod;
    private static boolean sShizukuMethodResolved = false;

    /** Must be called once from the Application / Activity. */
    public static void init(Context context) {
        if (context != null) {
            APP = context.getApplicationContext();
        }
        if (sInitialized) {
            return;
        }
        sInitialized = true;
        android.util.Log.d("KozShell", "Shell.init: APP=" + APP);
        try {
            Shizuku.addBinderReceivedListenerSticky(() -> {
                android.util.Log.d("KozShell", "Shizuku onBinderReceivedSticky");
                notifyStateChanged();
            });
            Shizuku.addBinderDeadListener(() -> {
                android.util.Log.d("KozShell", "Shizuku onBinderDead");
                notifyStateChanged();
            });
            Shizuku.addRequestPermissionResultListener((requestCode, grantResult) -> {
                android.util.Log.d("KozShell", "Shizuku onRequestPermissionResult: code=" + requestCode + ", result=" + grantResult);
                notifyStateChanged();
            });
        } catch (Throwable t) {
            android.util.Log.e("KozShell", "Shizuku listener registration failed", t);
        }
        try {
            Stellar.INSTANCE.addBinderReceivedListenerSticky(() -> {
                android.util.Log.d("KozShell", "Stellar onBinderReceivedSticky");
                notifyStateChanged();
            }, MAIN);
            Stellar.INSTANCE.addBinderDeadListener(() -> {
                android.util.Log.d("KozShell", "Stellar onBinderDead");
                notifyStateChanged();
            }, MAIN);
            Stellar.INSTANCE.addRequestPermissionResultListener((requestCode, granted, retry) -> {
                android.util.Log.d("KozShell", "Stellar onRequestPermissionResult: code=" + requestCode + ", granted=" + granted);
                notifyStateChanged();
            }, MAIN);
        } catch (Throwable t) {
            android.util.Log.e("KozShell", "Stellar listener registration failed", t);
        }
    }

    public static void addStateChangeListener(OnBridgeStateChangeListener listener) {
        if (listener != null && !STATE_LISTENERS.contains(listener)) {
            STATE_LISTENERS.add(listener);
        }
    }

    public static void removeStateChangeListener(OnBridgeStateChangeListener listener) {
        STATE_LISTENERS.remove(listener);
    }

    public static void notifyStateChanged() {
        MAIN.post(() -> {
            for (OnBridgeStateChangeListener l : STATE_LISTENERS) {
                try {
                    l.onBridgeStateChanged();
                } catch (Throwable ignored) { }
            }
        });
    }

    public static boolean isPackageInstalled(Context ctx, String pkg) {
        if (ctx == null || pkg == null) return false;
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isShizukuAvailable() {
        try {
            boolean r = Shizuku.pingBinder();
            android.util.Log.d("KozShell", "isShizukuAvailable: " + r);
            return r;
        } catch (Throwable t) {
            android.util.Log.d("KozShell", "isShizukuAvailable fail: " + t.getMessage());
            return false;
        }
    }

    public static boolean isShizukuGranted() {
        try {
            boolean avail = isShizukuAvailable();
            int perm = avail ? Shizuku.checkSelfPermission() : -1;
            boolean granted = avail && (perm == PackageManager.PERMISSION_GRANTED);
            android.util.Log.d("KozShell", "isShizukuGranted: avail=" + avail + ", perm=" + perm + ", granted=" + granted);
            return granted;
        } catch (Throwable t) {
            android.util.Log.d("KozShell", "isShizukuGranted fail: " + t.getMessage());
            return false;
        }
    }

    public static boolean isShizukuReady() {
        return isShizukuGranted();
    }

    @android.annotation.SuppressLint("RestrictedApi")
    public static boolean isStellarAvailable() {
        try {
            boolean r = Stellar.INSTANCE.getBinder() != null && Stellar.INSTANCE.pingBinder();
            android.util.Log.d("KozShell", "isStellarAvailable: " + r);
            return r;
        } catch (Throwable t) {
            android.util.Log.d("KozShell", "isStellarAvailable fail: " + t.getMessage());
            return false;
        }
    }

    public static boolean isStellarReady() {
        return isStellarGranted();
    }

    public static boolean isStellarGranted() {
        try {
            boolean avail = isStellarAvailable();
            boolean perm = avail && Stellar.INSTANCE.checkSelfPermission("stellar");
            android.util.Log.d("KozShell", "isStellarGranted: avail=" + avail + ", perm=" + perm);
            return perm;
        } catch (Throwable t) {
            android.util.Log.d("KozShell", "isStellarGranted fail: " + t.getMessage());
            return false;
        }
    }

    /**
     * Determines which bridge is currently active and preferred.
     * Takes user preference into account.
     */
    public static BridgeType getActiveBridge() {
        BridgeType pref = sUserBridgePreference;
        if (pref == BridgeType.SHIZUKU) return BridgeType.SHIZUKU;
        if (pref == BridgeType.STELLAR) return BridgeType.STELLAR;

        // AUTO
        if (isShizukuReady()) return BridgeType.SHIZUKU;
        if (isStellarReady()) return BridgeType.STELLAR;
        if (isShizukuAvailable()) return BridgeType.SHIZUKU;
        if (isStellarAvailable()) return BridgeType.STELLAR;
        return BridgeType.AUTO;
    }

    public static String getActiveBridgeName() {
        if ((sPreferBuiltIn || sForceBuiltInSession) && isBuiltInReady()) {
            return APP != null ? APP.getString(R.string.bridge_builtin_name) : "内置通道";
        }
        BridgeType b = getActiveBridge();
        switch (b) {
            case SHIZUKU: return "Shizuku";
            case STELLAR: return "Stellar";
            default:
                if (isShizukuReady()) return "Shizuku";
                if (isStellarReady()) return "Stellar";
                if (isBuiltInReady()) return APP != null ? APP.getString(R.string.bridge_builtin_name) : "内置通道";
                return "Shell";
        }
    }

    /** 用户当前选择的桥（未就绪时也能正确显示，不再一律显示 Stellar）。 */
    public static String getPreferredBridgeName() {
        if (sPreferBuiltIn || sForceBuiltInSession) {
            return APP != null ? APP.getString(R.string.bridge_builtin_name) : "内置通道";
        }
        BridgeType pref = sUserBridgePreference;
        if (pref == BridgeType.SHIZUKU) return "Shizuku";
        if (pref == BridgeType.STELLAR) return "Stellar";
        return "Shell";
    }

    /** True when at least one bridge is fully connected and ready to execute commands. */
    public static boolean ready() {
        if ((sPreferBuiltIn || sForceBuiltInSession) && isBuiltInReady()) {
            return true;
        }
        BridgeType pref = sUserBridgePreference;
        if (pref == BridgeType.SHIZUKU) {
            return isShizukuReady();
        } else if (pref == BridgeType.STELLAR) {
            return isStellarReady();
        }
        return isShizukuReady() || isStellarReady() || isBuiltInReady();
    }

    private static Runnable sPendingShizukuPerm;

    public static boolean requestShizukuPermission(int requestCode) {
        try {
            if (isShizukuAvailable() && !isShizukuGranted()) {
                Shizuku.requestPermission(requestCode);
                return true;
            }
        } catch (Throwable t) {
            android.util.Log.w("KozShell", "requestShizukuPermission fail: " + t.getMessage(), t);
        }
        return false;
    }

    public static boolean requestStellarPermission(int requestCode) {
        try {
            if (isStellarAvailable() && !isStellarGranted()) {
                Stellar.INSTANCE.requestPermission("stellar", requestCode);
                return true;
            }
        } catch (Throwable t) {
            android.util.Log.w("KozShell", "requestStellarPermission fail: " + t.getMessage(), t);
        }
        return false;
    }

    /** Launch another app package via its launcher intent. */
    public static boolean launchApp(Context ctx, String pkg) {
        Context targetCtx = ctx != null ? ctx : APP;
        if (targetCtx == null || pkg == null) return false;
        try {
            Intent it = targetCtx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                targetCtx.startActivity(it);
                return true;
            }
        } catch (Throwable t) {
            android.util.Log.w("KozShell", "launchApp fail (" + pkg + "): " + t.getMessage());
        }
        return false;
    }

    /**
     * Bring Shizuku to the foreground and request authorization shortly after.
     * On ColorOS / custom Shizuku builds, requesting permission while Shizuku stays
     * backgrounded can be suppressed or obscured by background-launch restrictions.
     */
    public static boolean openShizukuAndRequestPermission(Context ctx, int requestCode) {
        boolean jumped = launchApp(ctx, SHIZUKU_PKG);
        if (sPendingShizukuPerm != null) {
            MAIN.removeCallbacks(sPendingShizukuPerm);
        }
        if (jumped) {
            sPendingShizukuPerm = () -> requestShizukuPermission(requestCode);
            MAIN.postDelayed(sPendingShizukuPerm, 350L);
        } else {
            sPendingShizukuPerm = null;
            requestShizukuPermission(requestCode);
        }
        return jumped;
    }

    private static String resolvePreferredBridgePackage() {
        if (APP == null) return null;
        BridgeType pref = sUserBridgePreference;
        if (pref == BridgeType.SHIZUKU) {
            if (isPackageInstalled(APP, SHIZUKU_PKG)) return SHIZUKU_PKG;
            if (isPackageInstalled(APP, STELLAR_PKG)) return STELLAR_PKG;
            return null;
        }
        if (pref == BridgeType.STELLAR) {
            if (isPackageInstalled(APP, STELLAR_PKG)) return STELLAR_PKG;
            if (isPackageInstalled(APP, SHIZUKU_PKG)) return SHIZUKU_PKG;
            return null;
        }
        if (isShizukuAvailable()) return SHIZUKU_PKG;
        if (isStellarAvailable()) return STELLAR_PKG;
        if (isPackageInstalled(APP, SHIZUKU_PKG)) return SHIZUKU_PKG;
        if (isPackageInstalled(APP, STELLAR_PKG)) return STELLAR_PKG;
        return null;
    }

    /** If binder is alive but permission is not yet granted, prompt system grant dialog. */
    public static boolean requestPermissionIfAvailable(int requestCode) {
        BridgeType pref = sUserBridgePreference;
        if (pref == BridgeType.STELLAR) {
            if (requestStellarPermission(requestCode)) return true;
            if (requestShizukuPermission(requestCode)) return true;
        } else {
            if (requestShizukuPermission(requestCode)) return true;
            if (requestStellarPermission(requestCode)) return true;
        }
        return false;
    }

    /** True when the returned text means "the shell channel itself is broken". */
    public static boolean isChannelError(String s) {
        if (s == null) return true;
        return s.contains("EXEC_ERROR")
                || s.contains("WAIT_ERROR")
                || s.contains("NO_PROCESS")
                || s.contains("Service not connected")
                || s.contains("DeadObjectException")
                || s.contains("binder died");
    }

    /**
     * Best-effort recovery when the shell service/binder died mid-run.
     */
    public static boolean recover(long timeoutMs) {
        if (ready()) return true;
        if ((sPreferBuiltIn || sForceBuiltInSession) && sBuiltIn != null && sBuiltIn.isPaired()) {
            try {
                // 1.5s 上限：recover(0) 也可能被 UI 线程调用，不能在这里做长 mDNS 发现。
                if (sBuiltIn.tryReconnect(timeoutMs > 0 ? timeoutMs : 1_500L)) {
                    return true;
                }
            } catch (Throwable ignored) { }
            if (sForceBuiltInSession) {
                return ready();
            }
        }
        try {
            String pkg = resolvePreferredBridgePackage();
            if (SHIZUKU_PKG.equals(pkg)) {
                openShizukuAndRequestPermission(APP, 1001);
            } else if (pkg != null) {
                launchApp(APP, pkg);
            }
        } catch (Throwable ignored) { }
        return timeoutMs > 0 ? waitReady(timeoutMs) : ready();
    }

    /** Wait until at least one shell binder is available. */
    public static boolean waitReady(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (ready()) return true;
            try { Thread.sleep(200); } catch (InterruptedException e) { return false; }
        }
        return false;
    }

    // ---- Process Abstraction ----

    public interface RemoteProcess {
        InputStream getInputStream();
        InputStream getErrorStream();
        OutputStream getOutputStream();
        boolean waitForTimeout(long timeout, java.util.concurrent.TimeUnit unit) throws InterruptedException;
        int exitValue();
        void destroy();
    }

    private static final class StellarProcess implements RemoteProcess {
        private final StellarRemoteProcess proc;
        StellarProcess(StellarRemoteProcess proc) { this.proc = proc; }
        @Override public InputStream getInputStream() { return proc.getInputStream(); }
        @Override public InputStream getErrorStream() { return proc.getErrorStream(); }
        @Override public OutputStream getOutputStream() { return proc.getOutputStream(); }
        @Override public boolean waitForTimeout(long timeout, java.util.concurrent.TimeUnit unit) throws InterruptedException {
            return proc.waitForTimeout(timeout, unit);
        }
        @Override public int exitValue() { return proc.exitValue(); }
        @Override public void destroy() { proc.destroy(); }
    }

    private static final class ShizukuProcess implements RemoteProcess {
        private final ShizukuRemoteProcess proc;
        ShizukuProcess(ShizukuRemoteProcess proc) { this.proc = proc; }
        @Override public InputStream getInputStream() { return proc.getInputStream(); }
        @Override public InputStream getErrorStream() { return proc.getErrorStream(); }
        @Override public OutputStream getOutputStream() { return proc.getOutputStream(); }
        @Override public boolean waitForTimeout(long timeout, java.util.concurrent.TimeUnit unit) throws InterruptedException {
            return proc.waitForTimeout(timeout, unit);
        }
        @Override public int exitValue() { return proc.exitValue(); }
        @Override public void destroy() { proc.destroy(); }
    }

    private static ShizukuRemoteProcess newShizukuProcess(String[] argv, String[] envp, String dir) {
        if (!sShizukuMethodResolved) {
            sShizukuMethodResolved = true;
            try {
                sShizukuNewProcessMethod = Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                sShizukuNewProcessMethod.setAccessible(true);
            } catch (Throwable ignored) { }
        }
        if (sShizukuNewProcessMethod != null) {
            try {
                Object res = sShizukuNewProcessMethod.invoke(null, (Object) argv, (Object) envp, dir);
                if (res instanceof ShizukuRemoteProcess) {
                    return (ShizukuRemoteProcess) res;
                }
            } catch (Throwable ignored) { }
        }
        // Direct AIDL fallback
        try {
            android.os.IBinder binder = Shizuku.getBinder();
            if (binder == null) return null;
            moe.shizuku.server.IShizukuService service = moe.shizuku.server.IShizukuService.Stub.asInterface(binder);
            if (service == null) return null;
            moe.shizuku.server.IRemoteProcess remote = service.newProcess(argv, envp, dir);
            if (remote == null) return null;
            java.lang.reflect.Constructor<ShizukuRemoteProcess> ctor =
                    ShizukuRemoteProcess.class.getDeclaredConstructor(moe.shizuku.server.IRemoteProcess.class);
            ctor.setAccessible(true);
            return ctor.newInstance(remote);
        } catch (Throwable ignored) { }
        return null;
    }

    private static RemoteProcess spawnProcess(String[] argv, String[] envp, String dir) {
        if ((sPreferBuiltIn || sForceBuiltInSession) && isBuiltInReady()) {
            try {
                RemoteProcess p = sBuiltIn.spawnProcess(argv, envp, dir);
                if (p != null) return p;
            } catch (Throwable ignored) { }
        }
        BridgeType bridge = getActiveBridge();
        if (bridge == BridgeType.SHIZUKU) {
            try {
                ShizukuRemoteProcess p = newShizukuProcess(argv, envp, dir);
                if (p != null) return new ShizukuProcess(p);
            } catch (Throwable ignored) { }
            if (isStellarReady()) {
                try {
                    StellarRemoteProcess p = Stellar.INSTANCE.newProcess(argv, envp, dir);
                    if (p != null) return new StellarProcess(p);
                } catch (Throwable ignored) { }
            }
        } else if (bridge == BridgeType.STELLAR) {
            try {
                StellarRemoteProcess p = Stellar.INSTANCE.newProcess(argv, envp, dir);
                if (p != null) return new StellarProcess(p);
            } catch (Throwable ignored) { }
            if (isShizukuReady()) {
                try {
                    ShizukuRemoteProcess p = newShizukuProcess(argv, envp, dir);
                    if (p != null) return new ShizukuProcess(p);
                } catch (Throwable ignored) { }
            }
        } else {
            if (isShizukuReady()) {
                try {
                    ShizukuRemoteProcess p = newShizukuProcess(argv, envp, dir);
                    if (p != null) return new ShizukuProcess(p);
                } catch (Throwable ignored) { }
            }
            if (isStellarReady()) {
                try {
                    StellarRemoteProcess p = Stellar.INSTANCE.newProcess(argv, envp, dir);
                    if (p != null) return new StellarProcess(p);
                } catch (Throwable ignored) { }
            }
        }
        if (isBuiltInReady()) {
            try {
                RemoteProcess p = sBuiltIn.spawnProcess(argv, envp, dir);
                if (p != null) return p;
            } catch (Throwable ignored) { }
        }
        return null;
    }

    /** Execute one shell command (through /system/bin/sh -c) and return combined output. */
    public static String exec(String cmd) {
        return execRetry(cmd, 120, 3);
    }

    /**
     * Execute a command, retrying when the shell channel itself is broken.
     */
    public static String execRetry(String cmd, int timeoutSec, int attempts) {
        String result = execTimeout(cmd, timeoutSec);
        for (int i = 1; i < attempts && isChannelError(result); i++) {
            if (sBuiltIn != null && (sPreferBuiltIn || sForceBuiltInSession)) {
                try { sBuiltIn.onChannelError(); } catch (Throwable ignored) { }
            }
            recover(8000L);
            try {
                Thread.sleep(600L);
            } catch (InterruptedException e) {
                return result;
            }
            result = execTimeout(cmd, timeoutSec);
        }
        return result;
    }

    /** Execute one shell command with a hard timeout in seconds. */
    public static String execTimeout(String cmd, int timeoutSec) {
        return execTimeout(cmd, timeoutSec, null);
    }

    /**
     * Execute one shell command with a hard timeout.  When [doneMarker] shows up
     * in the combined output the command counts as finished even if the remote
     * stream stays open.  A payload can leave a background child holding an
     * inherited stdio fd; before this, the reader waited for EOF, so the UI sat
     * on the kernel stage while the root had already landed.
     */
    public static String execTimeout(String cmd, int timeoutSec, String doneMarker) {
        final String marker = doneMarker == null || doneMarker.isEmpty() ? null : doneMarker;
        String[] argv = new String[]{"sh", "-c", cmd};
        String[] envp = new String[]{
                "PATH=/data/local/tmp:/sbin:/system/sbin:/system/bin:/system/xbin:/system_ext/bin"
        };
        RemoteProcess proc = null;
        try {
            proc = spawnProcess(argv, envp, "/data/local/tmp");
            if (proc == null) return "<NO_PROCESS>";
        } catch (Throwable t) {
            return "<EXEC_ERROR: " + t.getMessage() + ">";
        }

        final RemoteProcess p = proc;
        final StringBuilder out = new StringBuilder();
        Thread rd = new Thread(() -> {
            try (InputStream in = p.getInputStream();
                 InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                char[] buf = new char[4096];
                int n;
                while ((n = reader.read(buf)) > 0) {
                    synchronized (out) {
                        out.append(buf, 0, n);
                    }
                }
            } catch (Throwable ignored) { }
        });
        Thread re = new Thread(() -> {
            try (InputStream in = p.getErrorStream();
                 InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                char[] buf = new char[4096];
                int n;
                while ((n = reader.read(buf)) > 0) {
                    synchronized (out) {
                        out.append(buf, 0, n);
                    }
                }
            } catch (Throwable ignored) { }
        });
        rd.setDaemon(true);
        re.setDaemon(true);
        rd.start();
        re.start();

        try {
            if (marker == null) {
                boolean done = p.waitForTimeout(timeoutSec, java.util.concurrent.TimeUnit.SECONDS);
                if (!done) {
                    try { p.destroy(); } catch (Throwable ignored) { }
                    synchronized (out) {
                        out.append("\n<TIMEOUT after ").append(timeoutSec).append("s>");
                    }
                }
            } else {
                long deadline = System.currentTimeMillis() + (long) timeoutSec * 1000L;
                boolean sawMarker = false;
                boolean done = false;
                while (true) {
                    long left = deadline - System.currentTimeMillis();
                    if (left <= 0L) break;
                    boolean hit;
                    synchronized (out) {
                        hit = out.indexOf(marker) >= 0;
                    }
                    if (hit) {
                        done = true;
                        sawMarker = true;
                        break;
                    }
                    if (p.waitForTimeout(Math.min(left, 250L),
                            java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        done = true;
                        break;
                    }
                }
                if (sawMarker) {
                    // The marker normally arrives just before the stream closes;
                    // give it a moment so a healthy run releases its ADB session,
                    // and cut it when an inherited fd keeps it open.
                    if (!p.waitForTimeout(2, java.util.concurrent.TimeUnit.SECONDS)) {
                        try { p.destroy(); } catch (Throwable ignored) { }
                    }
                } else if (!done) {
                    try { p.destroy(); } catch (Throwable ignored) { }
                    synchronized (out) {
                        out.append("\n<TIMEOUT after ").append(timeoutSec).append("s>");
                    }
                }
            }
        } catch (Throwable t) {
            try { p.destroy(); } catch (Throwable ignored) { }
            synchronized (out) {
                out.append("\n<WAIT_ERROR: ").append(t.getMessage()).append(">");
            }
        }
        try { rd.join(2000); re.join(2000); } catch (InterruptedException ignored) { }
        synchronized (out) {
            return out.toString();
        }
    }

    /** Read a whole remote file. */
    public static String readFile(String path) {
        return exec("cat " + quote(path) + " 2>/dev/null");
    }

    /**
     * Write a local stream to a remote path, THROUGH the shell process.
     */
    public static boolean writeFile(String dest, InputStream data) {
        String[] argv = new String[]{"sh", "-c", "cat > " + quote(dest)};
        String[] envp = new String[]{"PATH=/sbin:/system/bin:/system/xbin"};
        RemoteProcess proc;
        try {
            proc = spawnProcess(argv, envp, "/data/local/tmp");
            if (proc == null) return false;
        } catch (Throwable t) {
            return false;
        }
        try (OutputStream os = proc.getOutputStream()) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = data.read(buf)) > 0) os.write(buf, 0, n);
            os.flush();
        } catch (Throwable t) {
            try { proc.destroy(); } catch (Throwable ignored) { }
            return false;
        }
        boolean done = false;
        try {
            done = proc.waitForTimeout(180, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Throwable ignored) { }
        if (!done) {
            try { proc.destroy(); } catch (Throwable ignored) { }
            return false;
        }
        try {
            return proc.exitValue() == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String shellQuote(String s) {
        return quote(s);
    }

    private static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    public static final class RootProbe {
        public final String selinux;
        public final boolean ksuSysfs;
        public final String companion;
        public final boolean repairWorkerAlive;
        public final boolean suUid0;
        public final boolean stageLogThisBoot;
        public final int stageManagerType;
        public final String stageManagerVersion;

        public final boolean legacyCompanionFlag;
        public final boolean channelError;

        RootProbe(String selinux, boolean ksuSysfs, String companion,
                  boolean repairWorkerAlive, boolean suUid0,
                  boolean stageLogThisBoot, int stageManagerType, String stageManagerVersion,
                  boolean legacyCompanionFlag, boolean channelError) {
            this.selinux = selinux == null ? "" : selinux;
            this.ksuSysfs = ksuSysfs;
            this.companion = companion == null ? "none" : companion;
            this.repairWorkerAlive = repairWorkerAlive;
            this.suUid0 = suUid0;
            this.stageLogThisBoot = stageLogThisBoot;
            this.stageManagerType = stageManagerType;
            this.stageManagerVersion = stageManagerVersion == null ? "" : stageManagerVersion;
            this.legacyCompanionFlag = legacyCompanionFlag;
            this.channelError = channelError;
        }

        public boolean companionLoaded() {
            return !this.companion.isEmpty() && !"none".equals(this.companion);
        }

        public boolean hasLiveMarker() {
            return this.ksuSysfs || this.suUid0 || this.stageLogThisBoot;
        }
    }

    private static final String PROBE_SCRIPT =
            "SE=$(getenforce 2>/dev/null); "
            + "KSU=0; for M in kernelsu kernelsu_next ksunext sukisu ksu fina finasu resukisu bakasu yukisu; do "
            + "if [ -d /sys/module/$M ]; then KSU=1; break; fi; done; "
            + "if [ \"$KSU\" = 0 ]; then grep -qE '^(kernelsu|kernelsu_next|ksunext|sukisu|ksu|fina|finasu|resukisu|bakasu|yukisu)[[:space:]]' /proc/modules 2>/dev/null && KSU=1; fi; "
            + "SU=0; "
            + "if [ \"$(id -u 2>/dev/null)\" = \"0\" ]; then SU=1; "
            + "else SU_OUT=$(timeout 3 su -c id 2>/dev/null); "
            + "case \"$SU_OUT\" in *uid=0*) SU=1 ;; esac; fi; "
            + "STG=0; MTYPE=-1; MTVER=\"\"; "
            // 引擎在成功收尾时写 /data/local/tmp/cve99491/manager_active：
            // boot_id / manager_type / manager_pkg / version。boot_id 可跨框架软重启。
            + "if [ -f /data/local/tmp/cve99491/manager_active ]; then "
            + "  CB=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null); "
            + "  MB=$(head -n1 /data/local/tmp/cve99491/manager_active 2>/dev/null); "
            + "  MT2=$(sed -n '2p' /data/local/tmp/cve99491/manager_active 2>/dev/null); "
            + "  MV=$(sed -n '4p' /data/local/tmp/cve99491/manager_active 2>/dev/null); [ -n \"$MV\" ] && MTVER=$MV; "
            + "  if [ -n \"$CB\" ] && [ \"$CB\" = \"$MB\" ]; then STG=1; case \"$MT2\" in [0-9]) MTYPE=$MT2 ;; esac; fi; "
            + "fi; "
            + "echo \"KOZPROBE,$SE,$KSU,none,0,$SU,$STG,$MTYPE,0,$MTVER\"";

    private static RootProbe parseProbeOutput(String raw) {
        if (raw == null) {
            return new RootProbe("", false, "none", false, false, false, -1, "", false, true);
        }
        if (isChannelError(raw)) {
            return new RootProbe("", false, "none", false, false, false, -1, "", false, true);
        }
        if (raw.contains("Permission Denial") || raw.contains("requires permission")) {
            return new RootProbe("未授权", false, "none", false, false, false, -1, "", false, true);
        }
        for (String line : raw.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("KOZPROBE,")) {
                String[] p = trimmed.split(",", -1);
                if (p.length >= 9) {
                    int mtype = -1;
                    try {
                        mtype = Integer.parseInt(p[7].trim());
                    } catch (Throwable ignored) {
                    }
                    return new RootProbe(
                            p[1].trim(),
                            "1".equals(p[2].trim()),
                            p[3].trim(),
                            "1".equals(p[4].trim()),
                            "1".equals(p[5].trim()),
                            "1".equals(p[6].trim()),
                            mtype,
                            p.length >= 10 ? p[9].trim() : "",
                            "1".equals(p[8].trim()),
                            false
                    );
                }
            }
        }
        return new RootProbe("", false, "none", false, false, false, -1, "", false, true);
    }

    /**
     * 一次性探测当前系统的临时 root 存活指标（通过 Shizuku / Stellar Shell 通道）。
     */
    public static RootProbe probeRoot(boolean allowRetry) {
        String raw = allowRetry ? execRetry(PROBE_SCRIPT, 8, 2) : execTimeout(PROBE_SCRIPT, 8);
        return parseProbeOutput(raw);
    }

    /**
     * 当 Shizuku / Stellar 未连接时，直接尝试通过 App 自身已授权的 su 探测 root 与管理器状态。
     * 若当前未取得 su 授权或超时，快速返回 null。
     */
    public static RootProbe probeRootViaDirectSu() {
        Process proc = null;
        try {
            proc = new ProcessBuilder("su", "-c", PROBE_SCRIPT)
                    .redirectErrorStream(true)
                    .start();
            final java.io.InputStream is = proc.getInputStream();
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                } catch (Throwable ignored) {
                }
            }, "koz-su-probe");
            reader.setDaemon(true);
            reader.start();
            boolean finished = proc.waitFor(1500L, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (!finished) {
                proc.destroyForcibly();
                return null;
            }
            reader.join(300L);
            if (proc.exitValue() != 0) {
                return null;
            }
            RootProbe p = parseProbeOutput(sb.toString());
            return p.channelError ? null : p;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (proc != null) {
                try {
                    proc.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Run a callback on the UI thread. */
    public static void ui(Runnable r) {
        MAIN.post(r);
    }
}
