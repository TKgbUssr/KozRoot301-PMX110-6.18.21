package com.KozOnekey

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 多源更新检查：GitHub 官方接口 + 常用的 GitHub 镜像。
 *
 * 只读取 Release 的版本号 / 说明 / 资产地址，不上传任何数据。所有源并发发起，
 * 取最先拿到的成功结果；这样 GitHub 直连被墙时，镜像仍然能让检查在十几秒内结束。
 * 手动检查与启动自动检查都走这里，UI 只负责展示结果。
 */
object UpdateChecker {
    private const val TAG = "KozUpdate"

    /** 发布仓库（只读公开仓库，不需要 token）。 */
    const val REPO = "TKgbUssr/KozRoot301-PMX110-6.18.21"

    private const val APK_PREFIX = "KozRoot301"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val ATOM = "https://github.com/$REPO/releases.atom"

    /** 镜像前缀：既是 API 的转发前缀，也用来改写下载地址。 */
    private val MIRRORS = listOf(
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://ghproxy.net/"
    )

    data class Release(
        val tag: String,
        val notes: String,
        /** 已经过当前源改写、可直接打开的 APK 地址 */
        val apkUrl: String,
        /** github.com 上的原始 APK 地址，用于换镜像重试 */
        val apkGithubUrl: String,
        val pageUrl: String,
        val sizeBytes: Long,
        val source: String
    )

    data class Result(val ok: Boolean, val release: Release?, val error: String?)

    private data class Source(
        val label: String,
        val url: String,
        val atom: Boolean,
        val rewrite: (String) -> String
    )

    private val sources: List<Source> = buildList {
        add(Source("GitHub", API, atom = false) { it })
        add(Source("GitHub", ATOM, atom = true) { it })
        for (prefix in MIRRORS) {
            add(Source("GitHub 镜像", prefix + API, atom = false) { url -> prefix + url })
            add(Source("GitHub 镜像", prefix + ATOM, atom = true) { url -> prefix + url })
        }
    }

    /** 后台检查，[callback] 一定在主线程回调。 */
    fun check(context: Context, callback: (Result) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val best = AtomicReference<Release?>(null)
        val bestAt = AtomicReference(0L)
        val failure = AtomicReference<String?>(null)
        val done = CountDownLatch(sources.size)
        val pool = Executors.newFixedThreadPool(sources.size)

        for (source in sources) {
            pool.execute {
                try {
                    val release = fetch(source)
                    if (release != null) {
                        val previous = best.get()
                        if (previous == null || compareVersion(release.tag, previous.tag) > 0) {
                            if (best.compareAndSet(previous, release)) {
                                bestAt.set(System.currentTimeMillis())
                            }
                        }
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t.message ?: t.javaClass.simpleName)
                    Log.d(TAG, "source ${source.label} failed: ${t.message}")
                } finally {
                    done.countDown()
                }
            }
        }

        Thread {
            val deadline = System.currentTimeMillis() + 20_000L
            try {
                while (true) {
                    val allDone = done.await(150, TimeUnit.MILLISECONDS)
                    val hit = best.get()
                    // 拿到结果后再多等 1.2s，让更快的镜像有机会报出更高版本；
                    // 但不为慢源买单，整体最多等 20s。
                    if (hit != null && System.currentTimeMillis() - bestAt.get() >= 1_200L) break
                    if (allDone || System.currentTimeMillis() >= deadline) break
                }
            } catch (_: InterruptedException) {
            }
            pool.shutdownNow()
            val release = best.get()
            val result = if (release != null) {
                Result(true, release, null)
            } else {
                Result(false, null, failure.get())
            }
            main.post { callback(result) }
        }.apply {
            isDaemon = true
            name = "koz-update-check"
            start()
        }
    }

    /** 是否比当前安装版本新；[current] 接受带不带 v 的写法。 */
    fun isNewer(tag: String, current: String): Boolean = compareVersion(tag, current) > 0

    fun openDownload(context: Context, release: Release): Boolean {
        val candidates = LinkedHashSet<String>()
        if (release.apkUrl.isNotEmpty()) candidates += release.apkUrl
        if (release.apkGithubUrl.isNotEmpty()) {
            for (prefix in MIRRORS) candidates += prefix + release.apkGithubUrl
        }
        for (url in candidates) {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return true
            } catch (t: Throwable) {
                Log.w(TAG, "open $url failed: ${t.message}")
            }
        }
        if (release.pageUrl.isNotEmpty()) {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(release.pageUrl))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return true
            } catch (_: Throwable) {
            }
        }
        return false
    }

    private fun fetch(source: Source): Release? {
        val body = httpGet(source.url) ?: return null
        return if (source.atom) parseAtom(body, source) else parseJson(body, source)
    }

    private fun parseJson(json: String, source: Source): Release? {
        val obj = try {
            JSONObject(json)
        } catch (_: Throwable) {
            return null
        }
        if (obj.optBoolean("draft") || obj.optBoolean("prerelease")) return null
        val tag = obj.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        val githubApk = defaultApkUrl(tag)
        var apk = githubApk
        var size = 0L
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                val adr = asset.optString("browser_download_url")
                if (adr.isNotEmpty()) apk = adr
                size = asset.optLong("size")
                if (name.startsWith(APK_PREFIX, ignoreCase = true)) break
            }
        }
        val page = obj.optString("html_url").ifEmpty { "https://github.com/$REPO/releases/tag/$tag" }
        return Release(
            tag = tag,
            notes = cleanNotes(obj.optString("body")),
            apkUrl = source.rewrite(apk),
            apkGithubUrl = githubApk,
            pageUrl = source.rewrite(page),
            sizeBytes = size,
            source = source.label
        )
    }

    private fun parseAtom(xml: String, source: Source): Release? {
        val entry = Regex("(?s)<entry>(.*?)</entry>").find(xml)?.groupValues?.get(1) ?: return null
        // 优先从 rel=alternate 的 tag 链接里取版本号：Release 可以自定义标题，
        // <title> 不一定是 tag。
        val href = Regex("(?s)<link[^>]*href=\"([^\"]*/releases/tag/[^\"]+)\"")
            .find(entry)?.groupValues?.get(1)
        val tag = href?.substringAfterLast("/releases/tag/")?.trim()?.takeIf { it.isNotEmpty() }
            ?: Regex("(?s)<title>(.*?)</title>").find(entry)?.groupValues?.get(1)
                ?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val githubApk = defaultApkUrl(tag)
        return Release(
            tag = tag,
            notes = "",
            apkUrl = source.rewrite(githubApk),
            apkGithubUrl = githubApk,
            pageUrl = source.rewrite("https://github.com/$REPO/releases/tag/$tag"),
            sizeBytes = 0L,
            source = source.label
        )
    }

    private fun defaultApkUrl(tag: String): String =
        "https://github.com/$REPO/releases/download/$tag/$APK_PREFIX-$tag.apk"

    private fun cleanNotes(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val text = raw.replace("\r\n", "\n").trim()
        return if (text.length > 1200) text.substring(0, 1200) + "…" else text
    }

    private fun httpGet(url: String): String? {
        var conn: HttpURLConnection? = null
        try {
            val parsed = URL(url)
            conn = (parsed.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 12_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "KozRoot301/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", "application/json, text/plain, */*")
                setRequestProperty("Cache-Control", "no-cache")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                Log.d(TAG, "GET $url -> HTTP $code")
                return null
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return if (text.length > 512 * 1024) text.substring(0, 512 * 1024) else text
        } catch (t: Throwable) {
            Log.d(TAG, "GET $url failed: ${t.message}")
            return null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** 版本比较：按 . 分段，数字段按数值、后缀段按字典序（5d76 > 5d75）。 */
    private fun compareVersion(aRaw: String, bRaw: String): Int {
        val a = normalize(aRaw)
        val b = normalize(bRaw)
        if (a == b) return 0
        val pa = a.split(".")
        val pb = b.split(".")
        val count = maxOf(pa.size, pb.size)
        for (i in 0 until count) {
            val sa = pa.getOrElse(i) { "0" }
            val sb = pb.getOrElse(i) { "0" }
            val c = compareSegment(sa, sb)
            if (c != 0) return c
        }
        return 0
    }

    private fun compareSegment(a: String, b: String): Int {
        val ra = Regex("^(\\d*)(.*)$").find(a) ?: return a.compareTo(b)
        val rb = Regex("^(\\d*)(.*)$").find(b) ?: return a.compareTo(b)
        val na = ra.groupValues[1].toIntOrNull() ?: 0
        val nb = rb.groupValues[1].toIntOrNull() ?: 0
        if (na != nb) return na.compareTo(nb)
        return ra.groupValues[2].compareTo(rb.groupValues[2], ignoreCase = true)
    }

    private fun normalize(v: String): String =
        v.trim().removePrefix("v").removePrefix("V").trim()
}
