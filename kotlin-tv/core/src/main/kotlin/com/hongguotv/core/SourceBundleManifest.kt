// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

data class SourceBundleManifest(val version: Long, val name: String, val notes: String,
    val minimumApp: Int, val configPath: String, val scriptPath: String,
    private val configHash: String, private val scriptHash: String) {
    fun verifyFiles(config: ByteArray, script: ByteArray) {
        require(config.size <= 64 * 1024 && script.size <= 2 * 1024 * 1024) { "内容源文件过大" }
        require(hash(config) == configHash && hash(script) == scriptHash) { "内容源文件校验失败，已保留当前版本" }
        PlaybackSourceProfile.parse(config)
    }
    companion object {
        fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        fun verify(bytes: ByteArray, signature: ByteArray, publicKey: ByteArray, appVersion: Int): SourceBundleManifest {
            require(bytes.size <= 32 * 1024 && signature.size <= 1024) { "更新清单过大" }
            val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicKey))
            require(Signature.getInstance("SHA256withRSA").run { initVerify(key); update(bytes); verify(signature) }) {
                "内容源签名校验失败，已保留当前版本"
            }
            val root = JSONObject(bytes.toString(Charsets.UTF_8))
            require(root.getInt("schema") == 1) { "请先更新播放器" }
            val version = root.getLong("versionCode"); require(version > 0)
            val minimum = root.getInt("minAppCode")
            require(minimum in 1..appVersion) { "此内容源需要新版播放器，请先更新 APK" }
            fun path(name: String): String = root.getString(name).also {
                require(it.matches(Regex("content-source/releases/$version/[a-zA-Z0-9._-]+"))) { "内容源文件路径无效" }
            }
            fun digest(name: String) = root.getString(name).also { require(it.matches(Regex("[a-f0-9]{64}"))) }
            return SourceBundleManifest(version, root.getString("versionName").take(80), root.optString("notes").take(2000),
                minimum, path("config"), path("script"), digest("configSha256"), digest("scriptSha256"))
        }
    }
}
