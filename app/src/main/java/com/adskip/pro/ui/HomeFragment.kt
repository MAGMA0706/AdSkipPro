package com.adskip.pro.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.adskip.pro.R
import com.adskip.pro.data.Prefs
import com.adskip.pro.data.Stats
import com.adskip.pro.databinding.DialogModeBinding
import com.adskip.pro.databinding.FragmentHomeBinding
import com.adskip.pro.service.SkipService
import com.adskip.pro.util.Notice
import com.adskip.pro.util.Notices
import com.adskip.pro.util.Permissions
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private var notices: List<Notice> = emptyList()

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(requireContext(), "没通知权限也能用，只是看不到计数", Toast.LENGTH_SHORT).show()
            }
            refresh()
        }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, saved: Bundle?) {
        binding.switchService.setOnClickListener { onSwitchTapped() }
        binding.rowMode.setOnClickListener { showModeDialog { refresh() } }

        binding.rowAccess.setOnClickListener { Permissions.openAccessibilitySettings(requireContext()) }
        binding.rowNotif.setOnClickListener { fixNotification() }
        binding.rowBattery.setOnClickListener { showBatteryGuide() }
        binding.rowCleanLock.setOnClickListener { showCleanLock() }
        binding.rowKeepAlive.setOnClickListener { showKeepAlive() }

        binding.rowDnsBlock.setOnClickListener {
            startActivity(Intent(requireContext(), BlockActivity::class.java))
        }

        binding.cardNotice.setOnClickListener { openNotice() }
        binding.cardNotice.setOnLongClickListener { refreshNoticeNow(); true }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        loadNotice()
    }

    /** 先显示上次缓存的，再后台拉最新的。 */
    private fun loadNotice() {
        val ctx = requireContext()
        renderNotices(Notices.cached(ctx))
        Notices.refresh(ctx) { list ->
            if (_binding != null && isAdded) renderNotices(list)
        }
    }

    /** 首页只放最新一条，其余进「全部公告」。 */
    private fun renderNotices(list: List<Notice>) {
        val b = _binding ?: return
        notices = list
        val n = list.firstOrNull()
        if (n == null) {
            b.cardNotice.visibility = View.GONE
            return
        }
        b.cardNotice.visibility = View.VISIBLE
        runCatching {
            b.tvNoticeTitle.text = RichText.toSpanned(n.title)
            b.tvNoticeBody.text = RichText.strip(n.body)
        }.onFailure {
            b.tvNoticeTitle.text = n.title
            b.tvNoticeBody.text = n.body
        }
        b.tvNoticeBody.visibility = if (b.tvNoticeBody.text.isBlank()) View.GONE else View.VISIBLE
        b.tvNoticeDate.text = n.date
        b.tvNoticeNew.visibility =
            if (Notices.hasUnread(requireContext(), list)) View.VISIBLE else View.GONE
        b.tvNoticeCount.text = if (list.size > 1) "· 共 ${list.size} 条 ›" else ""
    }

    /** 长按卡片强刷：改完 GitHub 上的 notice.json 想马上看到用这个。 */
    private fun refreshNoticeNow() {
        val ctx = requireContext()
        Notices.refresh(ctx) { list ->
            if (_binding == null) return@refresh
            renderNotices(list)
            Toast.makeText(
                ctx, if (list.isEmpty()) "刷新失败，还是离线缓存" else "公告已刷新", Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun openNotice() {
        val ctx = requireContext()
        if (notices.size > 1) {
            startActivity(Intent(ctx, NoticesActivity::class.java))
            return
        }
        val n = notices.firstOrNull() ?: return
        Notices.markRead(ctx, n)
        renderNotices(notices)
        NoticeDialog.show(ctx, n)
    }

    /** 打开防护要先选模式；关闭防护只能由用户去系统里关。 */
    private fun onSwitchTapped() {
        val ctx = requireContext()
        val running = SkipService.isEnabled(ctx)

        if (!binding.switchService.isChecked && running) {
            binding.switchService.isChecked = false
            showDisableDialog()
        } else {
            binding.switchService.isChecked = true
            showModeDialog(askToStart = true) {
                if (!SkipService.isEnabled(ctx)) {
                    Permissions.openAccessibilitySettings(ctx)
                    Toast.makeText(ctx, "在列表里找到「广告秒跳 Pro」并打开", Toast.LENGTH_LONG).show()
                } else {
                    refresh()
                }
            }
        }
    }

    private fun showModeDialog(askToStart: Boolean = false, onDone: () -> Unit) {
        val ctx = requireContext()
        val dialogBinding = DialogModeBinding.inflate(layoutInflater)
        var strict = Prefs.aggressive(ctx)

        fun paint() {
            dialogBinding.checkNormal.text = if (strict) "○" else "●"
            dialogBinding.checkNormal.setTextColor(
                ContextCompat.getColor(ctx, if (strict) R.color.text_tertiary else R.color.accent)
            )
            dialogBinding.checkStrict.text = if (strict) "●" else "○"
            dialogBinding.checkStrict.setTextColor(
                ContextCompat.getColor(ctx, if (strict) R.color.accent else R.color.text_tertiary)
            )
            dialogBinding.optionNormal.alpha = if (strict) 0.7f else 1f
            dialogBinding.optionStrict.alpha = if (strict) 1f else 0.7f
        }
        paint()

        dialogBinding.optionNormal.setOnClickListener { strict = false; paint() }
        dialogBinding.optionStrict.setOnClickListener { strict = true; paint() }

        MaterialAlertDialogBuilder(ctx)
            .setTitle(if (askToStart) "选择运行模式" else "运行模式")
            .setView(dialogBinding.root)
            .setPositiveButton(if (askToStart) "开始防护" else "保存") { _, _ ->
                Prefs.setAggressive(ctx, strict)
                onDone()
            }
            .setNegativeButton("取消") { _, _ ->
                if (askToStart) refresh()
            }
            .show()
    }

    private fun showDisableDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("关闭防护")
            .setMessage("安卓不允许应用自己关闭无障碍权限，需要去系统设置里手动关。")
            .setPositiveButton("去设置") { _, _ -> Permissions.openAccessibilitySettings(requireContext()) }
            .setNegativeButton("算了", null)
            .show()
    }

    private fun fixNotification() {
        val ctx = requireContext()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !Permissions.notificationGranted(ctx)) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            Permissions.openNotificationSettings(ctx)
        }
    }

    private fun refresh() {
        val ctx = requireContext()
        val running = SkipService.isEnabled(ctx)
        val state = Permissions.state(ctx)

        binding.tvStatus.text = if (running) "防护运行中" else "防护未开启"
        binding.tvStatus.setTextColor(
            ContextCompat.getColor(ctx, if (running) R.color.success else R.color.text_secondary)
        )
        binding.tvStatusDesc.text = when {
            running && Prefs.aggressive(ctx) -> "强制模式 · 倒计时角标也会点"
            running -> "普通模式 · 只点明确的跳过按钮"
            else -> "打开开关，选择模式后开始"
        }
        binding.switchService.isChecked = running

        binding.tvMode.text = if (Prefs.aggressive(ctx)) "强制模式" else "普通模式"

        binding.tvToday.text = Stats.todayCount(ctx).toString()
        binding.tvTotal.text = Stats.totalCount(ctx).toString()
        binding.tvApps.text = Stats.appCount(ctx).toString()

        val vpnOn = com.adskip.pro.service.DnsVpnService.isRunning()
        binding.tvDnsSub.text = if (vpnOn) {
            "已开启 · 今天挡下 ${com.adskip.pro.data.VpnStats.todayCount(ctx)} 次"
        } else {
            "未开启 · 测试版，可能误伤正常图片"
        }
        binding.tvDnsSub.setTextColor(
            ContextCompat.getColor(ctx, if (vpnOn) R.color.success else R.color.text_secondary)
        )

        val missing =
            listOf(state.accessibility, state.notification, state.battery, state.cleanLock).count { !it }
        binding.tvPermissionTitle.text =
            if (missing == 0) "权限状态 · 全部就绪" else "权限状态 · 还有 $missing 项没开"

        paintStatus(binding.tvAccessStatus, state.accessibility, "已开启", "未开启")
        paintStatus(binding.tvNotifStatus, state.notification, "已开启", "未开启")
        paintStatus(binding.tvBatteryStatus, state.battery, "已放行", "受限")
        paintStatus(binding.tvCleanLockStatus, state.cleanLock, "已加锁", "未加锁")

        renderRecent()
    }

    private fun paintStatus(view: TextView, ok: Boolean, okText: String, badText: String) {
        view.text = if (ok) okText else badText
        view.setTextColor(
            ContextCompat.getColor(requireContext(), if (ok) R.color.success else R.color.warning)
        )
    }

    private fun renderRecent() {
        val ctx = requireContext()
        val recent = Stats.topApps(ctx, 3)
        binding.recentBox.removeAllViews()
        if (recent.isEmpty()) {
            val tv = TextView(ctx)
            tv.text = "还没有记录，去打开一个有开屏广告的 App 试试"
            tv.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            tv.textSize = 12.5f
            binding.recentBox.addView(tv)
            return
        }
        recent.forEach { (pkg, count) ->
            val tv = TextView(ctx)
            tv.text = "${Stats.appName(ctx, pkg)} · $count 次"
            tv.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            tv.textSize = 14f
            tv.setPadding(0, 10, 0, 10)
            binding.recentBox.addView(tv)
        }
    }

    /** 电池优化：先给这台手机的具体路径，再跳系统设置。 */
    private fun showBatteryGuide() {
        val ctx = requireContext()
        MaterialAlertDialogBuilder(ctx)
            .setTitle("电池优化 · ${com.adskip.pro.util.BrandTips.brandName}的放行方法")
            .setMessage(com.adskip.pro.util.BrandTips.batterySteps() +
                "\n\n不同品牌入口名字不一样，按上面的顺序找就行；实在找不到，点下面的按钮直接进系统的电池设置。")
            .setPositiveButton("去放行") { _, _ ->
                Permissions.requestIgnoreBatteryOptimization(ctx)
            }
            .setNegativeButton("知道了", null)
            .show()
    }

    /** 清理锁：让用户在最近任务里锁住本应用，一键清理才不会把它杀掉。 */
    private fun showCleanLock() {
        val ctx = requireContext()
        val ok = com.adskip.pro.data.Prefs.cleanLockOk(ctx)
        val builder = MaterialAlertDialogBuilder(ctx)
            .setTitle(if (ok) "清理锁 · 已确认加锁" else "清理锁 · 按这台手机的方法加")
            .setMessage(com.adskip.pro.util.BrandTips.cleanLockSteps() +
                "\n\n加了锁，「一键清理」才不会把后台服务干掉——隐身模式下尤其需要，因为最近任务里都看不到它了。")
            .setPositiveButton(if (ok) "还是锁好了" else "我已加锁") { _, _ ->
                com.adskip.pro.data.Prefs.setCleanLockOk(ctx, true)
                Toast.makeText(ctx, "已记录。被清掉过的话，回头把锁重新加上", Toast.LENGTH_SHORT).show()
                refresh()
            }
        if (ok) builder.setNeutralButton("没锁上，重置") { _, _ ->
            com.adskip.pro.data.Prefs.setCleanLockOk(ctx, false)
            refresh()
        }
        builder.setNegativeButton("等会儿", null).show()
    }

    private fun showKeepAlive() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("后台保活 · ${com.adskip.pro.util.BrandTips.brandName}")
            .setMessage(com.adskip.pro.util.BrandTips.fullGuide())
            .setPositiveButton("去应用设置") { _, _ ->
                runCatching {
                    val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    i.data = Uri.parse("package:${requireContext().packageName}")
                    startActivity(i)
                }
            }
            .setNegativeButton("知道了", null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
