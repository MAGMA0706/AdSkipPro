package com.adskip.pro.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.adskip.pro.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val version: String,
    val notes: String,
    val downloadUrl: String,
    /** true = 这条信息是走加速线路拿到的，下载也直接走加速。 */
    val viaProxy: Boolean = false
)

/**
 * 检查更新。地址写死，用户改不了。
 *
 * 仓库根目录的 version.json 就是版本公告：
 *   {"version":"2.3","notes":"修了 xx","url":"下载页或 APK 直链"}
 * 改这个文件 = 发版，客户端启动时自动比对。
 */
object UpdateChecker {

    private const val OWNER = "MAGMA0706"
    private const val REPO = "AdSkipPro"

    /**
     * raw.githubusercontent 有约 5 分钟 CDN 缓存，发版后立刻点检查会拿到旧版本。
     * 所以真实版本号不靠它：直接看 releases/latest 的 302 跳转，这个不缓存、改完立刻生效；
     * raw 的 version.json 只用来补一句更新说明。
     */
    const val VERSION_URL = "https://raw.githubusercontent.com/$OWNER/$REPO/main/version.json"

    private const val LATEST_URL = "https://github.com/$OWNER/$REPO/releases/latest"

    /** 加速线路。第一条实测常挂，只留能用的那条。 */
    private val PROXIES = listOf("https://gh-proxy.com/")

    private val main = Handler(Looper.getMainLooper())

    fun currentVersion(): String = BuildConfig.VERSION_NAME

    /**
     * @param forceProxy true = 直接走加速线路，不再试直连
     */
    fun check(
        context: Context,
        silent: Boolean,
        forceProxy: Boolean = false,
        onResult: (Result<UpdateInfo?>) -> Unit
    ) {
        Thread {
            val result = runCatching { fetch(forceProxy) }
            main.post { onResult(result) }
        }.start()
    }

    /** 直连优先；直连拿不到版本就自动换加速线路，不用用户再点一次。 */
    private fun fetch(forceProxy: Boolean): UpdateInfo? {
        if (!forceProxy) {
            val info = runCatching { fetchDirect() }.getOrNull()
            if (info != null) return info
        }
        for (proxy in PROXIES) {
            val info = runCatching { fetchViaProxy(proxy) }.getOrNull()
            if (info != null) return info
        }
        return null
    }

    private fun fetchDirect(): UpdateInfo? {
        val tag = runCatching { latestTag() }.getOrNull()
        if (!tag.isNullOrBlank()) {
            val raw = runCatching { fetchRaw(VERSION_URL) }.getOrNull()
            val notes = if (raw != null && raw.version == tag) raw.notes else ""
            return UpdateInfo(
                version = tag,
                notes = notes.ifBlank { "有新版本可用，建议更新。" },
                downloadUrl = assetUrl(tag)
            )
        }
        // 仓库还没有 Release，或跳转拿不到，退回 version.json
        return runCatching { fetchRaw(VERSION_URL) }.getOrNull()
    }

    /** 加速线路只能代 raw，拿不到 releases 的跳转，所以版本号以 version.json 为准。 */
    private fun fetchViaProxy(proxy: String): UpdateInfo? {
        val info = fetchRaw(proxy + VERSION_URL) ?: return null
        return info.copy(viaProxy = true)
    }

    /** 读 releases/latest 的 302，从 Location 里抠出 tag 号。没有 Release 返回 null。 */
    private fun latestTag(): String? {
        val conn = URL(LATEST_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("User-Agent", "AdSkipPro/${currentVersion()}")
        val code = conn.responseCode
        val location = conn.getHeaderField("Location")
        conn.disconnect()

        if (code !in 300..399) return null
        val tag = location?.substringAfterLast("/tag/", "")?.trim().orEmpty()
        return tag.removePrefix("v").ifBlank { null }
    }

    private fun assetUrl(version: String): String =
        "https://github.com/$OWNER/$REPO/releases/download/v$version/AdSkipPro-v$version.apk"

    private fun fetchRaw(url: String): UpdateInfo? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "AdSkipPro/${currentVersion()}")
        conn.setRequestProperty("Cache-Control", "no-cache")
        if (conn.responseCode >= 400) {
            conn.disconnect()
            return null
        }
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()

        val json = JSONObject(text)
        val version = json.optString("version").removePrefix("v")
        if (version.isBlank()) return null
        return UpdateInfo(
            version = version,
            notes = json.optString("notes"),
            downloadUrl = json.optString("url").ifBlank { assetUrl(version) }
        )
    }

    /** 逐段比较，v2.2.1 > v2.2。 */
    fun isNewer(remote: String, current: String): Boolean {
        val a = remote.split(".", "-").mapNotNull { it.toIntOrNull() }
        val b = current.split(".", "-").mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun openDownload(context: Context, url: String) {
        if (url.isBlank()) return
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
