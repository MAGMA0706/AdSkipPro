package com.adskip.pro.util

import android.os.Build

/**
 * 按机型给设置路径。国内各家 ROM 的省电/自启动/清理锁藏的地方都不一样，
 * 与其让用户自己翻，不如直接把这台手机的路径写出来。
 */
object BrandTips {

    private val brand = Build.MANUFACTURER.lowercase()

    /** 机型叫法，对话框里显示用。 */
    val brandName: String
        get() = when {
            brand.contains("xiaomi") -> "小米"
            brand.contains("redmi") -> "红米"
            brand.contains("huawei") -> "华为"
            brand.contains("honor") -> "荣耀"
            brand.contains("oppo") -> "OPPO"
            brand.contains("oneplus") -> "一加"
            brand.contains("realme") -> "真我"
            brand.contains("vivo") -> "vivo"
            brand.contains("iqoo") -> "iQOO"
            brand.contains("samsung") -> "三星"
            brand.contains("meizu") -> "魅族"
            brand.contains("motorola") || brand.contains("lenovo") -> "摩托罗拉/联想"
            brand.contains("zte") || brand.contains("nubia") -> "中兴/努比亚"
            brand.contains("sony") -> "索尼"
            brand.contains("google") -> "原生安卓"
            else -> Build.MANUFACTURER
        }

    /** 电池优化怎么放行。 */
    fun batterySteps(): String = when {
        brand.contains("xiaomi") || brand.contains("redmi") ->
            "1. 设置 → 应用设置 → 应用管理 → 广告秒跳 Pro\n2. 点「省电策略」→ 选「无限制」\n3. 回上一页，把「自启动」打开"

        brand.contains("huawei") ->
            "1. 设置 → 应用和服务 → 启动管理\n2. 找到 广告秒跳 Pro，关掉「自动管理」\n3. 弹出的三个开关（自启动/关联启动/后台运行）全部允许"

        brand.contains("honor") ->
            "1. 设置 → 应用 → 启动管理\n2. 找到 广告秒跳 Pro，改成「手动管理」\n3. 三个开关全部允许；再去 电池 → 应用耗电管理 确认没被限制"

        brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme") ->
            "1. 设置 → 电池 → 更多设置（或「应用耗电管理」）\n2. 找到 广告秒跳 Pro → 选「允许完全后台行为」\n3. 设置 → 应用管理 → 广告秒跳 Pro → 打开「自启动」"

        brand.contains("vivo") || brand.contains("iqoo") ->
            "1. 设置 → 电池 → 后台耗电管理\n2. 找到 广告秒跳 Pro → 选「允许后台运行」\n3. 设置 → 应用与权限 → 权限管理 → 自启动，把本应用打开"

        brand.contains("samsung") ->
            "1. 设置 → 电池和设备维护 → 电池 → 后台使用限制\n2. 「从不休眠的应用」里加上 广告秒跳 Pro\n3. 设置 → 应用 → 广告秒跳 Pro → 电池 → 选「不受限制」"

        brand.contains("meizu") ->
            "1. 手机管家 → 电量管理 → 待机耗电管理\n2. 广告秒跳 Pro 选「允许后台运行」\n3. 设置 → 应用管理 → 广告秒跳 Pro，把「自启动」打开"

        else ->
            "1. 设置 → 应用 → 广告秒跳 Pro → 电池 → 选「不受限制」\n2. 同一页找到「自启动」并打开\n3. 找不到的话，去 设置 → 电池 → 电池优化，把本应用改成「不优化」"
    }

    /** 清理锁怎么加——防止一键清理把服务干掉，隐身模式下尤其重要。 */
    fun cleanLockSteps(): String = when {
        brand.contains("xiaomi") || brand.contains("redmi") ->
            "1. 打开「最近任务」（多任务键），找到 广告秒跳 Pro 的卡片\n2. 长按卡片（或往下滑一下）→ 点出现的「锁」图标 🔒\n3. 如果卡片已经不在了：手机管家 → 优化加速 → 右上角设置 → 加速白名单 → 加入本应用"

        brand.contains("huawei") || brand.contains("honor") ->
            "1. 打开「最近任务」，长按 广告秒跳 Pro 的卡片 → 点「锁」🔒\n2. 再去 手机管家 → 清理加速 → 白名单，把本应用加进去\n3. 顺手在 启动管理 里允许它的自启动（见电池那步）"

        brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme") ->
            "1. 打开「最近任务」，长按 广告秒跳 Pro 的卡片 → 点「锁定」🔒\n2. 手机管家 → 清理加速 → 白名单/保护名单，加入本应用"

        brand.contains("vivo") || brand.contains("iqoo") ->
            "1. 打开「最近任务」，长按 广告秒跳 Pro 的卡片 → 点「锁」🔒\n2. i管家 → 空间清理 → 白名单，把本应用加上"

        brand.contains("samsung") ->
            "1. 打开「最近任务」，长按 广告秒跳 Pro 的卡片 → 点「锁定」🔒（锁定后清理就不会杀掉它）"

        brand.contains("meizu") ->
            "1. 打开「最近任务」，下拉 广告秒跳 Pro 的卡片 → 点「锁」🔒\n2. 手机管家 → 清理加速 → 白名单，加入本应用"

        else ->
            "1. 打开「最近任务」，长按 广告秒跳 Pro 的卡片，点「锁定」或「锁」🔒\n2. 手机里有「清理/管家」类应用的话，把本应用加进它的清理白名单"
    }

    /** 电池 + 清理锁的完整说明，给「后台保活」用。 */
    fun fullGuide(): String =
        "【${brandName}的设置方法】\n\n🔋 电池别限制\n${batterySteps()}\n\n🔒 清理锁\n${cleanLockSteps()}"
}
