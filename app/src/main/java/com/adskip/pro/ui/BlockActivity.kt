package com.adskip.pro.ui

import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.adskip.pro.data.DomainList
import com.adskip.pro.data.VpnStats
import com.adskip.pro.databinding.ActivityBlockBinding
import com.adskip.pro.service.DnsVpnService
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** 域名拦截设置页：开关、统计、规则更新。 */
class BlockActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBlockBinding
    private val main = Handler(Looper.getMainLooper())
    private var ignoreSwitch = false

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) startVpn() else {
            toast("没给 VPN 权限，拦截开不了")
            syncSwitch()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBlockBinding.inflate(layoutInflater)
        setContentView(binding.root)

        DomainList.ensure(this)
        binding.btnBack.setOnClickListener { finish() }

        binding.switchVpn.setOnCheckedChangeListener { _, checked ->
            if (ignoreSwitch) return@setOnCheckedChangeListener
            if (checked) askConsent() else stopVpn()
        }

        binding.btnUpdate.setOnClickListener { update() }
        binding.btnStrict.setOnClickListener { toggleMode() }

        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun askConsent() {
        val intent = VpnService.prepare(this)
        if (intent != null) consent.launch(intent) else startVpn()
    }

    private fun startVpn() {
        runCatching {
            startService(Intent(this, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_START))
        }.onFailure { toast("启动失败：${it.message}") }
        main.postDelayed({ refresh() }, 600)
    }

    private fun stopVpn() {
        runCatching {
            startService(Intent(this, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_STOP))
        }
        main.postDelayed({ refresh() }, 400)
    }

    private fun syncSwitch() {
        ignoreSwitch = true
        binding.switchVpn.isChecked = DnsVpnService.isRunning()
        ignoreSwitch = false
    }

    private fun refresh() {
        syncSwitch()
        val on = DnsVpnService.isRunning()
        binding.tvState.text = if (on) "拦截中" else "未开启"
        binding.tvStateSub.text =
            if (on) "只有 DNS 走本机，其它流量不经过这里"
            else "开启后状态栏会出现钥匙图标"

        binding.tvToday.text = VpnStats.todayCount(this).toString()
        binding.tvTotal.text = VpnStats.totalCount(this).toString()
        binding.tvRules.text = DomainList.size().toString()
        binding.tvSource.text = "规则 · ${DomainList.sourceLabel}"

        binding.btnStrict.text = if (DomainList.isLight(this)) "换成完整规则" else "换成精简规则"
        val updated = VpnStats.updatedAt(this)
        binding.tvUpdated.text =
            if (updated.isBlank()) "还没更新过，现在用的是${DomainList.sourceLabel}清单"
            else "上次更新：$updated · ${DomainList.sourceLabel}"

        val top = VpnStats.topDomains(this, 3)
        binding.tvTop.text =
            if (top.isEmpty()) "" else "拦得最多：" + top.joinToString("、") { "${it.first}(${it.second})" }
    }

    private fun update() {
        binding.btnUpdate.isEnabled = false
        binding.btnStrict.isEnabled = false
        toast("正在拉最新规则，文件有点大，等一会")

        Thread {
            val result = DomainList.update(this) { msg -> main.post { toast(msg) } }

            main.post {
                binding.btnUpdate.isEnabled = true
                binding.btnStrict.isEnabled = true
                result.onSuccess {
                    VpnStats.setUpdatedAt(this, stamp())
                    toast("更新完成，共 $it 条")
                    refresh()
                }.onFailure { toast("更新失败：${it.message}") }
            }
        }.start()
    }

    private fun toggleMode() {
        if (DomainList.isLight(this)) {
            MaterialAlertDialogBuilder(this)
                .setTitle("换成完整规则")
                .setMessage("安装包自带的那份 AdRules，约 8 万条，覆盖更全，但个别图片、验证码可能加载不出来。\n\n切回去是本地操作，不用等下载。")
                .setPositiveButton("换") { _, _ ->
                    val n = DomainList.switchMode(this, false)
                    toast("已换成完整规则，共 $n 条")
                    refresh()
                }
                .setNegativeButton("算了", null)
                .show()
            return
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("换成精简规则")
            .setMessage("只留最典型的 1000 条，几乎不误杀，代价是有些广告域名拦不到。\n\n主要用来排查「是不是规则把正常功能拦坏了」。")
            .setPositiveButton("换") { _, _ ->
                val n = DomainList.switchMode(this, true)
                toast("已换成精简规则，共 $n 条")
                refresh()
            }
            .setNegativeButton("算了", null)
            .show()
    }

    private fun stamp(): String =
        java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date())

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
