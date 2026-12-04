package com.adskip.pro.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.adskip.pro.R
import com.adskip.pro.core.Rule
import com.adskip.pro.core.RuleEngine
import com.adskip.pro.data.LogBus
import com.adskip.pro.data.Prefs
import com.adskip.pro.data.RuleRepository
import com.adskip.pro.data.Stats

class SkipService : AccessibilityService() {

    companion object {
        @Volatile
        var alive: Boolean = false
            private set

        @Volatile
        private var instance: SkipService? = null

        /** 开关「隐身」或「通知」之后，通知要立刻收回 / 立刻恢复，不用等重启服务。 */
        fun syncNotification(context: Context) {
            if (!Prefs.enabled(context) || !Prefs.notify(context)) {
                hideNotification(context)
                return
            }
            instance?.showNotification(Stats.todayCount(context))
        }

        private const val THROTTLE_MS = 500L

        /** 开屏窗口：应用切到前台后这么久之内才找跳过按钮。 */
        private const val SPLASH_WINDOW_MS = 10_000L

        /** 同一次前台最多点两下，防止连点误伤。 */
        private const val MAX_CLICKS_PER_SESSION = 2

        /** 一次前台里最多认这么多个「新窗口」。开屏通常 1~2 个，再多就是用户在正常翻页了。 */
        private const val MAX_WINDOWS_PER_SESSION = 3

        /** 同一个应用静默这么久，再来事件就算重新进前台。 */
        private const val FOREGROUND_GAP_MS = 20_000L

        /** 全局兜底：一分钟最多点这么多下，防止在某个界面里连环跳。 */
        private const val MAX_CLICKS_PER_MINUTE = 8
        private const val CHANNEL_ID = "adskip_status"
        private const val NOTIF_ID = 1001

        /** 这些包不是应用界面：通知栏、系统弹窗。在里面点一下，轻则收起通知栏，重则误触。 */
        private val SYSTEM_PKGS = setOf(
            "com.android.systemui",
            "android",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller"
        )

        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, SkipService::class.java).flattenToString()
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { TextUtils.equals(it, expected) }
        }

        /** 进入后台静默时清掉已有的常驻通知。 */
        fun hideNotification(context: Context) {
            runCatching {
                androidx.core.app.NotificationManagerCompat.from(context).cancel(NOTIF_ID)
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastPkg = ""
    private var lastClickAt = 0L

    private var fgPkg = ""
    private var fgSince = 0L
    private var lastSeenAt = 0L
    private var sessionClicks = 0
    private var sessionWindows = 0
    private val recentClicks = ArrayDeque<Long>()

    private var cachedPkg = ""
    private var cachedRules: List<Rule> = emptyList()
    private var cachedVersion = -1

    override fun onServiceConnected() {
        super.onServiceConnected()
        alive = true
        instance = this
        if (Prefs.notify(this)) showNotification(Stats.todayCount(this))
    }

    override fun onDestroy() {
        alive = false
        instance = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 用户关了总开关就是关了：无障碍还开着也不干活，也不弹任何提示
        if (!Prefs.enabled(this)) return

        val type = event?.eventType ?: return
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return

        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (pkg in SYSTEM_PKGS) return
        if (pkg in Prefs.whitelist(this)) return

        val rules = rulesFor(pkg)
        if (rules.isEmpty()) return

        // 关键：当前真正在前台的是不是这个应用。下拉通知栏、来电、系统弹窗时
        // rootInActiveWindow 属于 systemui，这里直接不点，避免把通知栏点没了。
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return

        val now = SystemClock.uptimeMillis()

        // 只有「换了个应用」或者「这个应用安静了很久又回来」才算重新进前台。
        // 以前是按窗口变化重置的——结果用户在应用里翻一页，10 秒开屏窗口就重新计时，
        // 引擎一直以为还在开屏，见什么点什么，表现出来就是一直跳、返回也跳。
        if (pkg != fgPkg || now - lastSeenAt > FOREGROUND_GAP_MS) {
            fgPkg = pkg
            fgSince = now
            sessionClicks = 0
            sessionWindows = 0
        }
        lastSeenAt = now

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) sessionWindows++

        if (Prefs.splashOnly(this)) {
            if (now - fgSince > SPLASH_WINDOW_MS) return
            if (sessionWindows > MAX_WINDOWS_PER_SESSION) return
        }
        if (sessionClicks >= MAX_CLICKS_PER_SESSION) return

        // 全局刹车：一分钟内点太多次，直接停手，等下一分钟
        while (recentClicks.isNotEmpty() && now - recentClicks.first() > 60_000) {
            recentClicks.removeFirst()
        }
        if (recentClicks.size >= MAX_CLICKS_PER_MINUTE) return

        if (pkg == lastPkg && now - lastClickAt < THROTTLE_MS) return

        val hit = RuleEngine.find(root, rules, Prefs.aggressive(this)) ?: return

        lastClickAt = now
        lastPkg = pkg

        val delay = Prefs.delayMs(this)
        if (delay > 0) {
            handler.postDelayed({ if (stillActive(pkg, hit.node)) click(hit.node, pkg, hit.rule) }, delay.toLong())
        } else {
            click(hit.node, pkg, hit.rule)
        }
    }

    /** 延迟点击之前再确认一次：窗口可能已经被通知栏、弹窗或切后台抢走了。 */
    private fun stillActive(pkg: String, node: AccessibilityNodeInfo): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != pkg) return false
        if (!node.isVisibleToUser) return false
        return node.windowId == root.windowId
    }

    private fun rulesFor(pkg: String): List<Rule> {
        if (pkg != cachedPkg || cachedVersion != RuleRepository.version) {
            cachedRules = RuleRepository.rulesFor(this, pkg)
            cachedPkg = pkg
            cachedVersion = RuleRepository.version
        }
        return cachedRules
    }

    private fun click(node: AccessibilityNodeInfo, pkg: String, rule: Rule) {
        if (!stillActive(pkg, node)) return

        // 只认小目标：跳过大卡片、整块容器，避免「点一下跳到别的页面」
        val root = rootInActiveWindow
        val rootArea = root?.let { RuleEngine.areaOf(it) } ?: 0
        val maxArea = if (rootArea > 0) (rootArea * 0.12f).toInt() else Int.MAX_VALUE

        val target = RuleEngine.clickableOf(node, maxArea)
            ?: return   // 找不到又小又可点的祖先，宁可不点
        var ok = target.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true

        if (!ok) {
            // 自绘控件常常不可点，退化成手势点按；手势是全局坐标，落点前再确认一次窗口没变
            if (!stillActive(pkg, node)) return
            if (RuleEngine.areaOf(target) > maxArea) return
            val center = RuleEngine.centerOf(target)
            if (center != null) {
                val path = Path().apply { moveTo(center.first, center.second) }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 40))
                    .build()
                ok = dispatchGesture(gesture, null, null)
            }
        }
        if (!ok) return

        sessionClicks++
        recentClicks.addLast(SystemClock.uptimeMillis())
        val appName = RuleRepository.appLabel(this, pkg)
        Stats.record(this, pkg, appName)
        LogBus.add(appName, pkg, ruleLabel(rule))
        if (Prefs.notify(this)) showNotification(Stats.todayCount(this))
    }

    private fun ruleLabel(rule: Rule): String = when (rule.type) {
        com.adskip.pro.core.MatchType.ID -> "ID · ${rule.value}"
        com.adskip.pro.core.MatchType.COUNTDOWN -> "倒计时角标"
        else -> rule.value
    }

    private fun showNotification(count: Int) {
        // 通知看「总开关 + 通知」两个开关；隐身模式只管最近任务，不干扰通知
        if (!Prefs.enabled(this) || !Prefs.notify(this)) {
            hideNotification(this)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return

        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "运行状态", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                }
            )
        }

        val intent = PendingIntent.getActivity(
            this, 0,
            Intent(this, com.adskip.pro.ui.MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = androidx.core.app.NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_logs)
            .setContentTitle("广告秒跳 Pro 运行中")
            .setContentText("今日已跳过 $count 次")
            .setContentIntent(intent)
            .setOngoing(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW)
            .build()

        manager.notify(NOTIF_ID, notification)
    }
}
