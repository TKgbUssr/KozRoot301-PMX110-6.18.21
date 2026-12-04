package com.KozOnekey

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.File

/** Local run-history storage (same format as the previous app version). */
object RunStore {

    data class RunRecord(
        val file: File,
        val time: Long,
        val ok: Boolean,
        val seconds: Long,
        val estimated: Boolean = false
    )

    private fun dir(ctx: Context): File = File(ctx.filesDir, "runs").apply { mkdirs() }

    fun save(ctx: Context, ok: Boolean, seconds: Long, log: String) {
        saveRaw(ctx, System.currentTimeMillis(), ok, seconds, log)
    }

    private fun writeSynced(f: File, text: String) {
        java.io.FileOutputStream(f, false).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
    }

    private fun saveRaw(ctx: Context, time: Long, ok: Boolean, seconds: Long, log: String, estimated: Boolean = false, interrupted: Boolean = false) {
        try {
            val f = File(dir(ctx), time.toString() + ".txt")
            writeSynced(
                f,
                "TIME=" + time + "\n" +
                    "RESULT=" + (if (ok) "OK" else "FAIL") + "\n" +
                    "DURATION=" + seconds + "\n" +
                    (if (estimated) "EST=1\n" else "") +
                    (if (interrupted) "INTERRUPTED=1\n" else "") +
                    "===LOG===\n" + log
            )
            // keep newest 50
            val all = list(ctx)
            if (all.size > 50) all.drop(50).forEach { it.file.delete() }
        } catch (_: Throwable) {
        }
    }

    /**
     * 收尾阶段被“框架软重启（userspace reboot）”打断时，App 进程被杀，记录会被
     * recoverInterrupted() 标成失败；但内核模块仍在、root 实际已生效。这里在
     * 当前开机周期确认 root 生效后，把这类“中断”记录纠正为成功并注明原因，
     * 避免出现“日志失败、实际 root 可用”的误导。只改最新一条、只改本次开机内的记录。
     */
    fun reconcileInterruptedWithLiveRoot(ctx: Context): Int {
        return try {
            val bootWall = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
            for (r in list(ctx)) {
                if (r.ok) continue
                val text = try {
                    r.file.readText(Charsets.UTF_8)
                } catch (_: Throwable) {
                    continue
                }
                if (!text.contains("\nINTERRUPTED=1\n") && !text.startsWith("INTERRUPTED=1\n")) continue
                if (r.time < bootWall) continue
                val note = "\n[记录] 收尾阶段发生框架软重启（userspace reboot），" +
                    "内核模块仍存活、当前开机周期 root 实际已生效；本次记录已纠正为成功。\n"
                val fixed = text.replaceFirst("RESULT=FAIL", "RESULT=OK") +
                    if (text.endsWith("\n")) note.trimStart('\n') else note
                r.file.writeText(fixed, Charsets.UTF_8)
                return 1
            }
            0
        } catch (_: Throwable) {
            0
        }
    }

    /** 运行开始时创建增量日志文件（panic/重启后仍保留） */
    fun newInProgress(ctx: Context, start: Long): File? {
        return try {
            File(dir(ctx), "run_" + start + ".inprogress").apply {
                writeSynced(
                    this,
                    "TIME=" + start + "\nRESULT=RUNNING\nDURATION=0\n===LOG===\n"
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** 是否存在未收尾的运行（上次 panic / 被强制重启 / 进程被杀）。 */
    fun hasInProgress(ctx: Context): Boolean = try {
        dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".inprogress") }?.isNotEmpty() == true
    } catch (_: Throwable) {
        false
    }

    fun appendLog(file: File?, line: String) {
        if (file == null) return
        try {
            java.io.FileOutputStream(file, true).use { out ->
                out.write(line.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
        } catch (_: Throwable) {
        }
    }

    /** App 启动时把上次没跑完（panic/重启/被杀）的日志转成失败记录 */
    fun recoverInterrupted(ctx: Context): Int {
        var n = 0
        try {
            val files = dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".inprogress") } ?: return 0
            for (f in files) {
                try {
                    val text = f.readText(Charsets.UTF_8)
                    val time = Regex("TIME=(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull()
                        ?: System.currentTimeMillis()
                    val log = text.substringAfter("===LOG===\n", "")
                    // 用最后一条带时间戳的日志估算跑到哪一步（panic 通常在其后几秒）
                    val timeRe = Regex("\\[(\\d{1,2}):(\\d{2}):(\\d{2})\\]")
                    val lastMatch = timeRe.findAll(log).lastOrNull()
                    var est = -1L
                    if (lastMatch != null) {
                        val cal = java.util.Calendar.getInstance().apply { timeInMillis = time }
                        cal.set(java.util.Calendar.HOUR_OF_DAY, lastMatch.groupValues[1].toInt())
                        cal.set(java.util.Calendar.MINUTE, lastMatch.groupValues[2].toInt())
                        cal.set(java.util.Calendar.SECOND, lastMatch.groupValues[3].toInt())
                        cal.set(java.util.Calendar.MILLISECOND, 0)
                        var delta = (cal.timeInMillis - time) / 1000L
                        if (delta < 0) delta += 24 * 3600L
                        if (delta in 0..86400L) est = delta
                    }
                    val note = if (est >= 0) {
                        "\n[记录] 本次运行被中断（panic / 重启 / 进程被杀），用时为中断前最后一条日志的估算。\n"
                    } else {
                        "\n[记录] 本次运行被中断（panic / 重启 / 进程被杀），用时未知；以上为中断前日志。\n"
                    }
                    saveRaw(ctx, time, false, est, log + note, estimated = est >= 0, interrupted = true)
                    f.delete()
                    n++
                } catch (_: Throwable) {
                }
            }
            if (n > 0) {
                val all = list(ctx)
                if (all.size > 50) all.drop(50).forEach { it.file.delete() }
            }
        } catch (_: Throwable) {
        }
        return n
    }

    fun list(ctx: Context): List<RunRecord> {
        val files = dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".txt") } ?: return emptyList()
        return files.mapNotNull { f ->
            try {
                var time = 0L
                var ok = false
                var seconds = 0L
                var estimated = false
                f.bufferedReader(Charsets.UTF_8).use { r ->
                    while (true) {
                        val line = r.readLine() ?: break
                        when {
                            line.startsWith("TIME=") -> time = line.substring(5).toLongOrNull() ?: 0L
                            line.startsWith("RESULT=") -> ok = line.substring(7) == "OK"
                            line.startsWith("DURATION=") -> seconds = line.substring(9).toLongOrNull() ?: 0L
                            line.startsWith("EST=") -> estimated = line.substring(4) == "1"
                            line.startsWith("===LOG===") -> break
                        }
                    }
                }
                RunRecord(f, time, ok, seconds, estimated)
            } catch (_: Throwable) {
                null
            }
        }.sortedByDescending { it.time }
    }

    fun readLog(r: RunRecord): String {
        return try {
            r.file.readText(Charsets.UTF_8).substringAfter("===LOG===\n", "")
        } catch (_: Throwable) {
            ""
        }
    }

    fun deleteAll(ctx: Context): Int {
        var n = 0
        list(ctx).forEach { if (it.file.delete()) n++ }
        dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".inprogress") }?.forEach {
            it.delete()
            n++
        }
        return n
    }

    fun exportAll(ctx: Context): Int {
        val records = list(ctx)
        if (records.isEmpty()) return 0
        Shell.exec("mkdir -p /sdcard/Download/KozRoot 2>/dev/null")
        var n = 0
        records.forEach { r ->
            val name = "KozRoot-" + r.file.name
            val bytes = readLog(r).toByteArray(Charsets.UTF_8)
            if (Shell.writeFile("/sdcard/Download/KozRoot/" + name, ByteArrayInputStream(bytes))) n++
        }
        return n
    }

    fun exportOne(ctx: Context, r: RunRecord): Boolean {
        Shell.exec("mkdir -p /sdcard/Download/KozRoot 2>/dev/null")
        val bytes = readLog(r).toByteArray(Charsets.UTF_8)
        return Shell.writeFile("/sdcard/Download/KozRoot/KozRoot-" + r.file.name, ByteArrayInputStream(bytes))
    }
}
