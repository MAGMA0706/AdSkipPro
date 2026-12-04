package com.adskip.pro.util

import android.app.Activity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用内更新：直接下 APK → 拉起系统安装器，不跳浏览器。
 *
 * 全部失败时再退回「用浏览器打开 Release 页」。
 * 直连 GitHub 在国内经常超时，失败后给一键走加速镜像。
 */
object ApkUpdater {

    /** 加速线路。ghfast 实测经常连不上，去掉了，只留能用的那条。 */
    private val MIRRORS = listOf(
        "https://gh-proxy.com/"
    )

    private val main = Handler(Looper.getMainLooper())

    private enum class FailKind { TIMEOUT, NETWORK }

    /** 入口：检查完版本后调这个。 */
    fun start(activity: Activity, version: String, url: String, preferProxy: Boolean = false) {
        if (url.isBlank()) {
            toast(activity, "这条版本公告没给下载地址")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            MaterialAlertDialogBuilder(activity)
                .setTitle("需要安装权限")
                .setMessage("下载完成后要装新版本，得先允许「广告秒跳 Pro」安装应用。授权后回来再点一次更新就行。")
                .setPositiveButton("去授权") { _, _ ->
                    runCatching {
                        activity.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                                .setData(Uri.parse("package:${activity.packageName}"))
                        )
                    }
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        // 版本信息本来就是走加速拿到的，下载就别再直连干等一次超时
        downloadFlow(activity, version, url, mirrorIndex = if (preferProxy) 0 else -1)
    }

    private fun downloadFlow(activity: Activity, version: String, url: String, mirrorIndex: Int) {
        val realUrl = if (mirrorIndex < 0) url else MIRRORS[mirrorIndex] + url
        val cancelled = AtomicBoolean(false)

        val dp = activity.resources.displayMetrics.density
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * dp).toInt()
            setPadding(pad, (8 * dp).toInt(), pad, 0)
        }
        val tip = TextView(activity).apply {
            text = if (mirrorIndex < 0) "连接 GitHub…" else "走加速通道 ${mirrorIndex + 1}/${MIRRORS.size}"
            textSize = 13f
        }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        box.addView(tip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (10 * dp).toInt()).apply {
            topMargin = (14 * dp).toInt()
        })

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("正在下载 v$version")
            .setView(box)
            .setNegativeButton("取消") { _, _ -> cancelled.set(true) }
            .setCancelable(false)
            .show()

        fun fail(kind: FailKind, msg: String) {
            main.post {
                if (activity.isFinishing) return@post
                dialog.dismiss()
                showFailDialog(activity, version, url, mirrorIndex, kind, msg)
            }
        }

        Thread {
            var conn: HttpURLConnection? = null
            try {
                val target = File(activity.cacheDir, "update-$version.apk")
                if (target.exists()) target.delete()

                conn = open(realUrl)
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastPaint = 0L
                        while (true) {
                            if (cancelled.get()) {
                                target.delete()
                                return@Thread
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - lastPaint > 150) {
                                lastPaint = now
                                val pct = if (total > 0) (done * 100 / total).toInt() else -1
                                main.post {
                                    if (!activity.isFinishing) {
                                        bar.progress = pct.coerceAtLeast(0)
                                        tip.text = buildString {
                                            append(mb(done))
                                            if (total > 0) append(" / ").append(mb(total)).append(" · ").append(pct).append("%")
                                            else append(" · 已下载")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                conn.disconnect()

                if (target.length() < 1024) {
                    fail(FailKind.NETWORK, "下下来的文件不对，可能被拦截了")
                    return@Thread
                }
                main.post {
                    if (!activity.isFinishing) {
                        dialog.dismiss()
                        install(activity, target)
                    }
                }
            } catch (e: SocketTimeoutException) {
                fail(FailKind.TIMEOUT, "连接超时")
            } catch (e: Exception) {
                fail(FailKind.NETWORK, e.message ?: e.javaClass.simpleName)
            } finally {
                runCatching { conn?.disconnect() }
            }
        }.start()
    }

    private fun showFailDialog(
        activity: Activity, version: String, url: String, mirrorIndex: Int, kind: FailKind, msg: String
    ) {
        val next = mirrorIndex + 1
        val canMirror = next < MIRRORS.size

        val title = when (kind) {
            FailKind.TIMEOUT -> "连接 GitHub 超时"
            FailKind.NETWORK -> "下载失败"
        }
        val body = buildString {
            append("直连 GitHub 没成功：").append(msg).append("\n\n")
            if (canMirror) append("可以试试加速通道，走国内中转下载同一个安装包。")
            else append("加速通道也失败了，可能是网络整体不通，稍后再试，或者手动去 Release 页下载。")
        }

        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setMessage(body)

        if (canMirror) {
            builder.setPositiveButton(if (mirrorIndex < 0) "尝试加速 GitHub" else "换一条加速通道") { _, _ ->
                downloadFlow(activity, version, url, next)
            }
        } else {
            builder.setPositiveButton("用浏览器打开") { _, _ ->
                UpdateChecker.openDownload(activity, url)
            }
        }
        builder.setNegativeButton("取消", null).show()
    }

    private fun open(url: String): HttpURLConnection {
        var current = url
        repeat(5) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "AdSkipPro/${UpdateChecker.currentVersion()}")
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) error("重定向没给地址")
                current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
                return@repeat
            }
            if (code >= 400) {
                conn.disconnect()
                error("HTTP $code")
            }
            return conn
        }
        error("重定向次数太多")
    }

    private fun install(activity: Activity, file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            activity.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure {
            toast(activity, "拉起安装器失败：${it.message}")
        }
    }

    private fun mb(bytes: Long): String = String.format("%.1f MB", bytes / 1024.0 / 1024.0)

    private fun toast(activity: Activity, msg: String) {
        main.post {
            if (!activity.isFinishing) {
                android.widget.Toast.makeText(activity, msg, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}
