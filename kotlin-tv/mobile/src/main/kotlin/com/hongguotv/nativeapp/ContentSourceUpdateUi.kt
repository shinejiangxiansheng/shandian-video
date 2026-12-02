// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast

internal class ContentSourceUpdateUi(private val activity: Activity, private val manager: ContentSourceManager,
    private val changed: () -> Unit) {
    private var dialog: AlertDialog? = null
    private var closed = false
    fun close() { closed = true; dialog?.dismiss(); dialog = null }
    private fun alive() = !closed && !activity.isFinishing && !activity.isDestroyed
    private fun message(value: String) {
        if (alive()) AlertDialog.Builder(activity).setTitle("内容源更新").setMessage(value).setPositiveButton("知道了", null).show().also { dialog = it }
    }
    private fun <T> runWork(label: String, action: () -> T, done: (T) -> Unit) {
        dialog = AlertDialog.Builder(activity).setTitle("内容源更新").setMessage(label).setCancelable(false).create().also { it.show() }
        if (!manager.submit(action) { result ->
            dialog?.dismiss(); dialog = null
            if (alive()) result.fold(done) { error ->
                val detail = when (error) {
                    is java.net.UnknownHostException -> "无法连接 GitHub，请检查网络后重试"
                    is java.net.SocketTimeoutException -> "连接 GitHub 超时，请稍后重试"
                    is IllegalArgumentException, is IllegalStateException, is java.io.IOException -> error.message ?: "更新失败"
                    else -> "更新文件无法解析或运行"
                }
                message("$detail\n\n当前内容源保持不变。")
            }
        }) {
            dialog?.dismiss(); dialog = null
            Toast.makeText(activity, "内容源正在准备或更新，请稍后重试", Toast.LENGTH_SHORT).show()
        }
    }
    fun show() {
        if (dialog?.isShowing == true) return
        dialog = AlertDialog.Builder(activity).setTitle("内容源更新")
            .setMessage("当前版本：${manager.currentName}\n\n从你的 GitHub 仓库检查内容源配置与播放签名更新。校验成功后启用；收藏、历史和下载记录不受影响。")
            .setPositiveButton("检查更新") { _, _ -> check() }
            .setNeutralButton("恢复内置") { _, _ ->
                dialog = AlertDialog.Builder(activity).setTitle("恢复内置内容源？")
                    .setMessage("将恢复此安装包自带的内容源配置。")
                    .setPositiveButton("恢复") { _, _ -> runWork("正在恢复内置内容源…", { manager.restoreBuiltin() }) {
                        changed(); message("已恢复内置内容源：${manager.currentName}")
                    } }.setNegativeButton("取消", null).show()
            }.setNegativeButton("取消", null).show()
    }
    private fun check() = runWork("正在连接 GitHub 检查更新…", { manager.check() }) { release ->
        if (release.manifest.version <= manager.currentVersion) {
            message("当前已是最新内容源版本：${manager.currentName}")
        } else {
            dialog = AlertDialog.Builder(activity).setTitle("发现内容源更新")
                .setMessage("${manager.currentName} → ${release.manifest.name}\n\n${release.manifest.notes}")
                .setPositiveButton("更新并启用") { _, _ -> runWork("正在下载、校验并测试内容源…", { manager.update(release) }) {
                    changed(); message("更新成功，已启用：${manager.currentName}\n下次请求播放地址时生效。")
                } }.setNegativeButton("取消", null).show()
        }
    }
}
