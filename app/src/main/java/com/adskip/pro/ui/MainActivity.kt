package com.adskip.pro.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.adskip.pro.App
import com.adskip.pro.BuildConfig
import com.adskip.pro.R
import com.adskip.pro.data.Prefs
import com.adskip.pro.databinding.ActivityMainBinding
import com.adskip.pro.util.ApkUpdater
import com.adskip.pro.util.Notices
import com.adskip.pro.util.PopupMode
import com.adskip.pro.util.RulesUpdater
import com.adskip.pro.util.UpdateChecker
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (savedInstanceState == null) {
            switchTo(HomeFragment())
        } else {
            binding.bottomNav.selectedItemId = R.id.nav_home
        }

        binding.glassBar.bindRoot(binding.root)

        binding.bottomNav.setOnItemSelectedListener { item ->
            val target = when (item.itemId) {
                R.id.nav_home -> HomeFragment()
                R.id.nav_rules -> RulesFragment()
                R.id.nav_logs -> LogsFragment()
                else -> SettingsFragment()
            }
            switchTo(target)
            binding.glassBar.refresh(220)
            true
        }

        checkUpdateOnLaunch()
        binding.root.postDelayed({ binding.glassBar.refresh(0) }, 300)

        App.takeCrash(this)?.let { showCrash(it) }
    }

    /** 上次崩了，把堆栈直接摆出来，方便截图定位。 */
    private fun showCrash(text: String) {
        val tv = android.widget.TextView(this).apply {
            setText(text)
            textSize = 11f
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(48, 32, 48, 16)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(tv) }
        MaterialAlertDialogBuilder(this)
            .setTitle("上次启动崩在这儿")
            .setView(scroll)
            .setPositiveButton("知道了") { _, _ -> }
            .setNeutralButton("复制") { _, _ ->
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", text))
            }
            .show()
    }

    /** 每次启动静默查一次：规则热更新 + 版本检查 + 公告，有新的才打扰。 */
    private fun checkUpdateOnLaunch() {
        runCatching { RulesUpdater.check(this) { /* 静默：成功就静默生效，失败不打扰 */ } }

        // 公告：按每条自己的弹窗策略决定，一次启动最多弹 3 条
        runCatching {
            Notices.refresh(this) { list ->
                if (isFinishing || isDestroyed) return@refresh
                val pending = list.filter { n ->
                    n.popupMode == PopupMode.ALWAYS ||
                        (n.popupMode == PopupMode.ONCE && Notices.isUnread(this, n))
                }.take(3)
                showNoticeQueue(pending, 0)
            }
        }

        runCatching {
            UpdateChecker.check(this, silent = true) { result ->
                if (isFinishing || isDestroyed) return@check
                val info = result.getOrNull() ?: return@check
                if (!UpdateChecker.isNewer(info.version, BuildConfig.VERSION_NAME)) return@check

                runCatching {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("发现新版本 v${info.version}")
                        .setMessage(info.notes.ifBlank { "有新版本可用，建议更新。" })
                        .setPositiveButton("下载") { _, _ ->
                            ApkUpdater.start(
                                this, info.version, info.downloadUrl, preferProxy = info.viaProxy
                            )
                        }
                        .setNegativeButton("以后再说", null)
                        .show()
                }
            }
        }
    }

    /** 一次启动可能有多条待弹，串着弹完，关掉一条自动弹下一条。 */
    private fun showNoticeQueue(list: List<com.adskip.pro.util.Notice>, index: Int) {
        if (index >= list.size || isFinishing || isDestroyed) return
        val n = list[index]
        Notices.markRead(this, n)
        runCatching {
            NoticeDialog.show(this, n) { showNoticeQueue(list, index + 1) }
        }.onFailure {
            showNoticeQueue(list, index + 1)
        }
    }

    /**
     * 隐身模式：退出到后台就把任务从「最近任务」里摘掉。
     * 不能在 onPause 里立刻做——跳去别的界面、转屏都会误杀。
     */
    override fun onStop() {
        super.onStop()
        if (!Prefs.hidden(this) || isChangingConfigurations) return
        mainHandler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            if (!App.isInForeground()) finishAndRemoveTask()
        }, 400)
    }

    private fun switchTo(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.tab_in, R.anim.tab_out)
            .replace(R.id.container, fragment)
            .commit()
    }
}
