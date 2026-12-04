package com.adskip.pro.data

import android.content.Context
import android.content.SharedPreferences

/** 全局设置。 */
object Prefs {
    private const val NAME = "adskip_pro"

    const val KEY_DELAY = "delay_ms"
    const val KEY_AGGRESSIVE = "aggressive"
    const val KEY_NOTIFY = "notify"
    const val KEY_WHITELIST = "whitelist"
    const val KEY_DISABLED_APPS = "disabled_apps"
    const val KEY_USER_RULES = "user_rules"
    const val KEY_HIDDEN = "hidden_mode"
    const val KEY_UPDATE_URL = "update_url"
    const val KEY_SPLASH_ONLY = "splash_only"
    const val KEY_NOTICE_SEEN = "notice_seen"
    const val KEY_NOTICE_READ = "notice_read_ids"
    const val KEY_CLEAN_LOCK = "clean_lock_ok"
    const val KEY_ENABLED = "service_enabled"

    fun sp(context: Context): SharedPreferences =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun delayMs(context: Context): Int = sp(context).getInt(KEY_DELAY, 0)

    fun setDelay(context: Context, ms: Int) {
        sp(context).edit().putInt(KEY_DELAY, ms.coerceIn(0, 1500)).apply()
    }

    fun aggressive(context: Context): Boolean = sp(context).getBoolean(KEY_AGGRESSIVE, false)

    fun setAggressive(context: Context, on: Boolean) {
        sp(context).edit().putBoolean(KEY_AGGRESSIVE, on).apply()
    }

    fun notify(context: Context): Boolean = sp(context).getBoolean(KEY_NOTIFY, true)

    fun setNotify(context: Context, on: Boolean) {
        sp(context).edit().putBoolean(KEY_NOTIFY, on).apply()
    }

    fun whitelist(context: Context): MutableSet<String> =
        HashSet(sp(context).getStringSet(KEY_WHITELIST, emptySet()) ?: emptySet())

    fun setWhitelist(context: Context, set: Set<String>) {
        sp(context).edit().putStringSet(KEY_WHITELIST, set).apply()
    }

    fun disabledApps(context: Context): MutableSet<String> =
        HashSet(sp(context).getStringSet(KEY_DISABLED_APPS, emptySet()) ?: emptySet())

    fun setDisabledApps(context: Context, set: Set<String>) {
        sp(context).edit().putStringSet(KEY_DISABLED_APPS, set).apply()
    }

    fun userRulesJson(context: Context): String = sp(context).getString(KEY_USER_RULES, "[]") ?: "[]"

    fun setUserRulesJson(context: Context, json: String) {
        sp(context).edit().putString(KEY_USER_RULES, json).apply()
    }

    /** 只在应用刚打开的那几秒里找跳过按钮，减少浏览过程中的误点。默认开。 */
    fun splashOnly(context: Context): Boolean = sp(context).getBoolean(KEY_SPLASH_ONLY, true)

    fun setSplashOnly(context: Context, on: Boolean) {
        sp(context).edit().putBoolean(KEY_SPLASH_ONLY, on).apply()
    }

    /** 隐身模式：退出后不出现在最近任务里。通知由 notify 单独控制。 */
    fun hidden(context: Context): Boolean = sp(context).getBoolean(KEY_HIDDEN, false)

    fun setHidden(context: Context, on: Boolean) {
        sp(context).edit().putBoolean(KEY_HIDDEN, on).apply()
    }

    /** 总开关。关掉就是真关掉，不看无障碍开没开，也不再提示。 */
    fun enabled(context: Context): Boolean = sp(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, on: Boolean) {
        sp(context).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    /** 清理锁：用户确认已在最近任务/管家里锁住本应用。开隐身模式前必须确认。 */
    fun cleanLockOk(context: Context): Boolean = sp(context).getBoolean(KEY_CLEAN_LOCK, false)

    fun setCleanLockOk(context: Context, ok: Boolean) {
        sp(context).edit().putBoolean(KEY_CLEAN_LOCK, ok).apply()
    }

    /** 更新源：GitHub release API 或返回 {version,notes,url} 的接口。留空表示未配置。 */
    fun updateUrl(context: Context): String = sp(context).getString(KEY_UPDATE_URL, "") ?: ""

    fun setUpdateUrl(context: Context, url: String) {
        sp(context).edit().putString(KEY_UPDATE_URL, url.trim()).apply()
    }

    /** 已读公告的 id 集合。多条公告共存，靠这个判断哪条还没看过。 */
    fun noticeReadIds(context: Context): MutableSet<String> {
        val s = sp(context)
        val set = HashSet(s.getStringSet(KEY_NOTICE_READ, emptySet()) ?: emptySet())
        // 老版本只存过「最后看的那一条」，迁移进来
        if (set.isEmpty()) {
            val legacy = s.getString(KEY_NOTICE_SEEN, "") ?: ""
            if (legacy.isNotBlank()) set += legacy
        }
        return set
    }

    fun markNoticeRead(context: Context, id: String) {
        if (id.isBlank()) return
        val set = noticeReadIds(context)
        if (!set.add(id)) return
        // 只留最近 200 条，防止无限长
        val trimmed = if (set.size > 200) set.toList().takeLast(200).toSet() else set
        sp(context).edit().putStringSet(KEY_NOTICE_READ, trimmed).apply()
    }
}
