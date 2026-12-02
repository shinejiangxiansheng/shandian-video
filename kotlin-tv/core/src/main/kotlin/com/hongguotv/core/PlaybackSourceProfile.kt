// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

/** Version 1 updates the GET wire profile; native decoders and account handling stay in the APK. */
class PlaybackSourceProfile private constructor(
    val endpoint: String?, private val query: Map<String, String>, private val headers: Map<String, String>
) {
    fun query(defaults: Map<String, String>, id: String, device: Map<String, String>, now: Long): Map<String, String> =
        LinkedHashMap(defaults).apply { query.forEach { (key, value) -> put(key, expand(value, id, device, now)) } }
    fun headers(id: String, device: Map<String, String>, now: Long): Map<String, String> =
        headers.mapValues { expand(it.value, id, device, now) }
    private fun expand(value: String, id: String, device: Map<String, String>, now: Long): String = when (value) {
        "@episode_id" -> id
        "@device_id" -> device.getValue("device_id")
        "@iid" -> device.getValue("iid")
        "@cdid" -> device.getValue("cdid")
        "@epoch_seconds" -> (now / 1000).toString()
        "@now_millis" -> now.toString()
        else -> value
    }
    companion object {
        fun parse(bytes: ByteArray): PlaybackSourceProfile {
            require(bytes.size <= 64 * 1024) { "内容源配置过大" }
            val root = JSONObject(bytes.toString(Charsets.UTF_8))
            require(root.getInt("schema") == 1) { "请更新播放器以支持新版内容源" }
            val endpoint = root.optString("endpoint").takeIf { it.isNotBlank() }?.also {
                val url = it.toHttpUrl()
                require(url.scheme == "https" && url.port == 443 && url.username.isEmpty() && url.password.isEmpty()
                    && url.query == null && url.fragment == null
                    && (url.host.endsWith(".fqnovel.com") || url.host.endsWith(".snssdk.com"))) { "内容源地址不符合要求" }
            }
            fun values(name: String): Map<String, String> {
                val obj = root.optJSONObject(name) ?: return emptyMap()
                require(obj.length() <= 100)
                return obj.keys().asSequence().associateWith { key ->
                    require(key.matches(Regex("[A-Za-z0-9_-]{1,80}")))
                    val value = obj.getString(key)
                    require(value.length <= 2048 && '\r' !in value && '\n' !in value)
                    if (value.startsWith("@")) require(value in setOf("@episode_id", "@device_id", "@iid", "@cdid", "@epoch_seconds", "@now_millis"))
                    value
                }
            }
            val query = values("query")
            val headers = values("headers")
            val allowed = setOf("user-agent", "accept", "sdk-version", "x-xs-from-web", "x-ss-req-ticket",
                "passport-sdk-version", "x-tt-request-tag", "x-vc-bdturing-sdk-version", "x-tt-dt")
            require(headers.keys.all { it.lowercase() in allowed }) { "配置包含不支持的请求头" }
            return PlaybackSourceProfile(endpoint, query, headers)
        }
    }
}
