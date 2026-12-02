// SPDX-License-Identifier: GPL-3.0-only
// Wire profile cross-checked with sunnysky123/hongguo-web c8b6c61 and OOIUa/hongguo-android.
package com.hongguotv.core

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

fun interface PlaybackHeaderSigner {
    fun sign(url: String, body: ByteArray?, now: Long, device: Map<String, String>): Map<String, String>
}

/** Android supplies a local, offline JS signing engine; no external signing service. */
object PortablePlayback {
    private data class Runtime(val signer: PlaybackHeaderSigner, val profile: PlaybackSourceProfile?)
    @Volatile private var runtime: Runtime? = null
    var signer: PlaybackHeaderSigner?
        get() = runtime?.signer
        set(value) { runtime = value?.let { Runtime(it, null) } }
    fun install(signing: PlaybackHeaderSigner, profile: PlaybackSourceProfile) { runtime = Runtime(signing, profile) }

    internal fun request(id: String, device: Map<String, String>, now: Long, signing: PlaybackHeaderSigner,
                         profile: PlaybackSourceProfile? = null): Request {
        require(id.matches(Regex("[0-9]{1,30}")))
        val values = linkedMapOf(
            "device_platform" to "android", "os" to "android", "ssmix" to "a",
            "cdid" to device.getValue("cdid"), "channel" to "vivo_8662_64", "aid" to "8662", "app_name" to "novelread",
            "version_code" to "73932", "version_name" to "7.3.9.32", "manifest_version_code" to "73932",
            "update_version_code" to "73932", "resolution" to "1920*1080", "dpi" to "280",
            "device_type" to "PGT-AN10", "device_brand" to "HONOR", "language" to "zh", "os_api" to "31",
            "os_version" to "12", "ac" to "wifi", "host_abi" to "arm64-v8a", "dragon_device_type" to "phone",
            "pv_player" to "73932", "compliance_status" to "0", "need_personal_recommend" to "1",
            "player_so_load" to "1", "is_android_pad_screen" to "0", "rom_version" to "V417IR+release-keys",
            "iid" to device.getValue("iid"), "device_id" to device.getValue("device_id"),
            "ts" to (now / 1000).toString(), "_rticket" to now.toString(),
            "video_id" to id, "video_id_type" to "0", "device_level" to "1", "need_all_video_definition" to "1",
            "video_platform" to "1024", "use_os_player" to "0")
        val parameters = profile?.query(values, id, device, now) ?: values
        val url = (profile?.endpoint ?: "https://api5-normal-sinfonlineb.fqnovel.com/reading/bookapi/video_tab/multi_video_model/v1/").toHttpUrl()
            .newBuilder().apply { parameters.forEach { (k,v) -> addQueryParameter(k,v) } }.build()
        val headers = signing.sign(url.toString(), null, now, parameters)
        RequestScope.ensureActive()
        val allowed = setOf("x-gorgon", "x-khronos", "x-ladon", "x-argus", "x-helios", "x-medusa")
        if (!headers.keys.map { it.lowercase() }.containsAll(allowed)) throw IOException("播放签名初始化未完成")
        return Request.Builder().url(url).get()
            .header("User-Agent", "com.phoenix.read/73932 (Linux; U; Android 12; zh_CN_#Hans; PGT-AN10; Build/V417IR;tt-ok/3.12.13.20)")
            .header("Accept", "application/json; charset=utf-8,application/x-protobuf")
            .header("sdk-version", "2").header("x-xs-from-web", "0").header("x-ss-req-ticket", now.toString())
            .header("passport-sdk-version", "50561").header("x-tt-request-tag", "t=0;n=0")
            .header("x-vc-bdturing-sdk-version", "3.7.2.cn").header("x-tt-dt", "")
            .apply { profile?.headers(id, device, now)?.forEach { (k,v) -> header(k,v) } }
            .apply { headers.filterKeys { it.lowercase() in allowed }.forEach { (k,v) -> header(k,v) } }.build()
    }

    internal fun ladder(id: String, device: Map<String, String>, http: OkHttpClient, now: Long,
                        acceptable: (Rendition) -> Boolean): StreamLadder {
        val active = runtime ?: throw IOException("播放签名初始化未完成")
        val transport = http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
        return RequestScope.execute(transport.newCall(request(id, device, now, active.signer, active.profile))) { response ->
            if (!response.isSuccessful) throw PlaybackSourceException(PlaybackSourceException.Reason.HTTP_REJECTED, response.code)
            val source = response.body?.source() ?: throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
            source.request(2 * 1024 * 1024L + 1)
            val size = source.buffer.size
            if (size > 2 * 1024 * 1024L) throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
            if (size == 0L) {
                if (!response.header("Retry-After").isNullOrBlank()) throw PlaybackServiceBackoffException()
                throw EmptyPlaybackResponseException("portable-tab=200/0B")
            }
            val root = runCatching { JSONObject(source.readUtf8()) }.getOrElse {
                throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
            }
            PlaybackModels.checkStatus(root)
            val data = root.optJSONObject("data")
            val rows = data?.optJSONObject("video_model_data") ?: data
            val row = rows?.optJSONObject(id)
            val model = PlaybackModels.objectValue(row?.opt("video_model"))
                ?: throw PlaybackSourceException(PlaybackSourceException.Reason.NO_PLAYABLE_SOURCE)
            MobilePlayback.compatibleLadder(model, transport, PlaybackModels.renditions(model), acceptable)
        }
    }
}
