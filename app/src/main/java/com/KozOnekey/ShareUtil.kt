package com.KozOnekey

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 调用安卓系统分享/导出面板（长文本或批量日志自动走 FileProvider 附件，避免 Binder 事务超限） */
object ShareUtil {
    private const val MAX_INLINE_CHARS = 65536

    fun shareText(ctx: Context, subject: String, text: String, preferFile: Boolean = false) {
        if (text.isEmpty()) return
        if (preferFile || text.length > MAX_INLINE_CHARS) {
            if (shareAsFile(ctx, subject, text)) return
        }
        try {
            val safeText = if (text.length > MAX_INLINE_CHARS) {
                text.take(MAX_INLINE_CHARS) + "\n...(日志较长已截断)..."
            } else {
                text
            }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, safeText)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(send, "导出日志").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(chooser)
        } catch (_: Throwable) {
        }
    }

    private fun shareAsFile(ctx: Context, subject: String, text: String): Boolean {
        return try {
            val dir = File(ctx.cacheDir, "shared_logs").apply { mkdirs() }
            // 清理上次遗留的临时分享文件
            dir.listFiles()?.forEach { old ->
                if (System.currentTimeMillis() - old.lastModified() > 3600_000L) {
                    old.delete()
                }
            }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val outFile = File(dir, "kozroot-logs-$stamp.txt")
            outFile.writeText(text, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(subject, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(send, "导出日志文件").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(chooser)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
