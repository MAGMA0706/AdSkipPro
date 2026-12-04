package com.adskip.pro.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 域名拦截清单。
 *
 * 安装包里直接带了 AdRules 的域名规则（8.5 万条，已剔除上游例外），开箱即用；
 * 另外还带一份 1000 条的精简表，误杀敏感时可以一键换过去。
 * “更新规则”从 AdRules 拉最新，写成本地副本，之后一直用这份。
 */
object DomainList {

    /** 精简表：1000 条，只收最典型的国内广告/统计域名。 */
    private const val ASSET_LIGHT = "blocklist.txt"

    /** 完整表：AdRules 域名规则，装完就能用，不用先联网。 */
    private const val ASSET_FULL = "blocklist_adrules.txt"

    /** 在线更新后的副本。 */
    private const val FILE_ONLINE = "blocklist_online.txt"

    private const val PREF_LIGHT = "domain_light"

    private const val ADRULES = "https://raw.githubusercontent.com/Cats-Team/AdRules/main/adblock.txt"

    @Volatile
    private var table: Set<String> = emptySet()

    @Volatile
    private var loaded = false

    @Volatile
    var sourceLabel: String = "内置"
        private set

    /** 当前是否用精简表。 */
    fun isLight(context: Context): Boolean = Prefs.sp(context).getBoolean(PREF_LIGHT, false)

    @Synchronized
    fun ensure(context: Context) {
        if (loaded) return
        loaded = true
        table = runCatching {
            if (isLight(context)) {
                return@runCatching parse(context.assets.open(ASSET_LIGHT).bufferedReader().readLines(), "精简")
            }
            val online = File(context.filesDir, FILE_ONLINE)
            if (online.exists()) {
                parse(online.readLines(), "在线")
            } else {
                parse(context.assets.open(ASSET_FULL).bufferedReader().readLines(), "内置")
            }
        }.getOrDefault(emptySet())
    }

    @Synchronized
    fun reload(context: Context) {
        loaded = false
        table = emptySet()
        ensure(context)
    }

    private fun parse(lines: List<String>, label: String): Set<String> {
        val set = HashSet<String>(lines.size.coerceAtLeast(16) * 2)
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) continue
            val d = sanitize(line) ?: continue
            set.add(d)
        }
        sourceLabel = label
        return set
    }

    /** 支持裸域名，也支持 AdGuard 的 ||domain^ 写法。 */
    private fun sanitize(line: String): String? {
        var s = line
        if (s.startsWith("@@")) return null
        if (s.startsWith("||")) s = s.removePrefix("||").substringBefore('^')
        s = s.trim().trimEnd('.').lowercase()
        if (s.isEmpty() || !s.contains('.')) return null
        if (s.any { it.isWhitespace() || it == '/' || it == '|' || it == '@' || it == '*' }) return null
        return s
    }

    fun size(): Int = table.size

    fun isBlocked(domain: String?): Boolean {
        if (domain.isNullOrBlank()) return false
        var d = domain.trim().trimEnd('.').lowercase()
        while (true) {
            if (d in table) return true
            val dot = d.indexOf('.')
            if (dot < 0) return false
            d = d.substring(dot + 1)
        }
    }

    fun isReady(): Boolean = loaded && table.isNotEmpty()

    /** 从 AdRules 拉最新规则，剔除上游自己写的例外（@@||domain^）。 */
    fun update(context: Context, onProgress: (String) -> Unit = {}): Result<Int> = runCatching {
        onProgress("下载中…")
        val conn = URL(ADRULES).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 60000
        conn.setRequestProperty("Cache-Control", "no-cache")
        val text = if (conn.responseCode in 200..299) {
            conn.inputStream.bufferedReader().use { it.readText() }
        } else {
            conn.disconnect(); error("HTTP ${conn.responseCode}")
        }
        conn.disconnect()

        onProgress("解析中…")
        val black = HashSet<String>(100_000)
        val white = HashSet<String>(4_000)
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("@@")) {
                sanitize(line.removePrefix("@@"))?.let { white.add(it) }
            } else if (line.startsWith("||")) {
                sanitize(line)?.let { black.add(it) }
            }
        }
        black.removeAll(white)
        require(black.size > 1000) { "解析结果太少，可能拉错了" }

        onProgress("写入中…")
        File(context.filesDir, FILE_ONLINE).writeText(
            buildString(black.size * 22) {
                append("# AdRules\n")
                black.forEach { append(it).append('\n') }
            }
        )
        Prefs.sp(context).edit().putBoolean(PREF_LIGHT, false).apply()
        table = black
        sourceLabel = "在线"
        black.size
    }

    /** 切换：true = 精简表，false = AdRules 表。两份都在本地，切换不联网。 */
    fun switchMode(context: Context, light: Boolean): Int {
        Prefs.sp(context).edit().putBoolean(PREF_LIGHT, light).apply()
        reload(context)
        return table.size
    }

    /** 删掉在线副本，回到安装包自带的那份。 */
    fun clearOnline(context: Context) {
        runCatching { File(context.filesDir, FILE_ONLINE).delete() }
        reload(context)
    }

    fun stats(context: Context): JSONObject = JSONObject()
}
