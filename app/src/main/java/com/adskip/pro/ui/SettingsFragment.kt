package com.adskip.pro.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.adskip.pro.BuildConfig
import com.adskip.pro.data.Prefs
import com.adskip.pro.databinding.FragmentSettingsBinding
import com.adskip.pro.service.SkipService
import com.adskip.pro.util.ApkUpdater
import com.adskip.pro.util.Notices
import com.adskip.pro.util.RulesUpdater
import com.adskip.pro.util.UpdateChecker
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private var ignoreHidden = false
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, saved: Bundle?) {
        val ctx = requireContext()

        val delay = Prefs.delayMs(ctx)
        binding.seekDelay.progress = delay
        binding.tvDelayValue.text = "$delay ms"
        binding.seekDelay.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.tvDelayValue.text = "$progress ms"
            }

            override fun onStartTrackingTouch(bar: SeekBar?) = Unit

            override fun onStopTrackingTouch(bar: SeekBar?) {
                Prefs.setDelay(ctx, bar?.progress ?: 0)
            }
        })

        binding.switchNotification.isChecked = Prefs.notify(ctx)
        binding.switchNotification.setOnCheckedChangeListener { _, checked ->
            Prefs.setNotify(ctx, checked)
            SkipService.syncNotification(ctx)
            Toast.makeText(
                ctx,
                if (checked) "通知已开，下拉就能看到运行状态" else "通知已关，服务仍在运行",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.switchHidden.isChecked = Prefs.hidden(ctx)
        binding.switchHidden.setOnCheckedChangeListener { _, checked ->
            if (ignoreHidden) return@setOnCheckedChangeListener
            if (checked && !Prefs.cleanLockOk(ctx)) {
                // 隐身模式下最近任务里看不到本应用，被一键清理就直接没了——先让用户加锁
                ignoreHidden = true
                binding.switchHidden.isChecked = false
                ignoreHidden = false
                requireCleanLockThenEnable()
                return@setOnCheckedChangeListener
            }
            Prefs.setHidden(ctx, checked)
            SkipService.syncNotification(ctx)
            Toast.makeText(
                ctx,
                if (checked) "已隐身：退出后不进最近任务；通知按上面的开关来"
                else "已退出隐身：最近任务恢复正常",
                Toast.LENGTH_LONG
            ).show()
        }

        binding.switchSplashOnly.isChecked = Prefs.splashOnly(ctx)
        binding.switchSplashOnly.setOnCheckedChangeListener { _, checked ->
            Prefs.setSplashOnly(ctx, checked)
            Toast.makeText(
                ctx,
                if (checked) "只在应用刚打开时识别，误点会更少" else "会一直识别，注意可能误点",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.rowCheckUpdate.setOnClickListener { checkUpdate() }
        binding.rowNotice.setOnClickListener { showNotice() }
        binding.rowWhitelist.setOnClickListener { editWhitelist() }

        updateVersionLabel()
        updateWhitelistText()
        refreshNoticeSub()
        binding.tvAbout.text = "广告秒跳 Pro v${BuildConfig.VERSION_NAME} · 仅检查更新时联网"
    }

    /** 开隐身前必须先加清理锁：隐身模式被清掉就找不回来了。 */
    private fun requireCleanLockThenEnable() {
        val ctx = requireContext()
        MaterialAlertDialogBuilder(ctx)
            .setTitle("先加一把清理锁")
            .setMessage(
                "隐身模式下，最近任务里看不到本应用。要是被「一键清理」清掉，后台服务就没了，而且找都找不回来。\n\n" +
                    "所以开之前，先照下面给 ${com.adskip.pro.util.BrandTips.brandName} 的方法加锁：\n\n" +
                    com.adskip.pro.util.BrandTips.cleanLockSteps()
            )
            .setPositiveButton("我已加锁，开隐身") { _, _ ->
                Prefs.setCleanLockOk(ctx, true)
                // 交给开关的正常逻辑去落库和提示
                binding.switchHidden.isChecked = true
            }
            .setNegativeButton("等会儿", null)
            .show()
    }

    private fun updateVersionLabel() {
        val ctx = requireContext()
        binding.tvVersion.text = "v${BuildConfig.VERSION_NAME} · 规则 ${RulesUpdater.localVersionLabel(ctx)}"
    }

    /** 一次检查两样：应用版本 + 规则包。forceProxy = 直接走加速线路重试。 */
    private fun checkUpdate(forceProxy: Boolean = false) {
        val ctx = requireContext()
        binding.tvUpdateHint.text = if (forceProxy) "走加速线路检查…" else "检查中…"

        RulesUpdater.check(ctx) { ruleResult ->
            UpdateChecker.check(ctx, silent = false, forceProxy = forceProxy) { appResult ->
                if (_binding == null) return@check
                binding.tvUpdateHint.text = "›"
                updateVersionLabel()

                val info = appResult.getOrNull()
                val hasNew = info != null &&
                    UpdateChecker.isNewer(info.version, BuildConfig.VERSION_NAME)

                val unreachable = appResult.isFailure || info == null
                val appMsg = when {
                    appResult.isFailure -> "应用：连不上 GitHub（${appResult.exceptionOrNull()?.message}）"
                    info == null -> if (forceProxy) "应用：加速线路也没通" else "应用：直连和加速线路都没通"
                    info.viaProxy && hasNew -> "应用：发现新版本 v${info.version}（加速线路）"
                    info.viaProxy -> "应用：已是最新 v${BuildConfig.VERSION_NAME}（加速线路）"
                    hasNew -> "应用：发现新版本 v${info.version}"
                    else -> "应用：已是最新 v${BuildConfig.VERSION_NAME}"
                }
                val ruleMsg = "规则：" + ruleResult.getOrElse { "检查失败（${it.message}）" }

                val builder = MaterialAlertDialogBuilder(ctx)
                    .setTitle("检查更新")
                    .setMessage("$appMsg\n$ruleMsg")

                if (hasNew && info != null) {
                    builder.setPositiveButton("下载新版") { _, _ ->
                        ApkUpdater.start(
                            requireActivity(), info.version, info.downloadUrl, preferProxy = info.viaProxy
                        )
                    }.setNegativeButton("以后再说", null)
                } else if (unreachable && !forceProxy) {
                    // 连不上就当场给加速线路，别等用户自己再点一遍
                    builder.setPositiveButton("走加速线路再试") { _, _ -> checkUpdate(true) }
                        .setNegativeButton("算了", null)
                } else {
                    builder.setPositiveButton("好", null)
                }
                builder.show()
            }
        }
    }

    /** 公告入口：有缓存先显示缓存，同时后台拉最新的。多条时进列表页。 */
    private fun showNotice() {
        val ctx = requireContext()
        startActivity(android.content.Intent(ctx, NoticesActivity::class.java))
    }

    private fun refreshNoticeSub() {
        val ctx = requireContext()
        val list = Notices.cached(ctx)
        val latest = list.firstOrNull()
        binding.tvNoticeSub.text = when {
            latest == null -> "查看最新公告"
            list.size > 1 -> {
                val unread = list.count { Notices.isUnread(ctx, it) }
                if (unread > 0) "共 ${list.size} 条 · $unread 条没看"
                else "共 ${list.size} 条公告"
            }
            Notices.isUnread(ctx, latest) -> "有新公告 · ${RichText.strip(latest.title)}"
            else -> RichText.strip(latest.title)
        }
    }

    override fun onResume() {
        super.onResume()
    }

    private fun updateWhitelistText() {
        val list = Prefs.whitelist(requireContext())
        binding.tvWhitelist.text = if (list.isEmpty()) "未设置" else "${list.size} 个应用不拦截"
    }

    private fun editWhitelist() {
        startActivity(android.content.Intent(requireContext(), AppPickerActivity::class.java))
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
