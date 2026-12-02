// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

/** Developer-only caller records counts/status, never device IDs, signatures, URLs or media keys. */
object PlaybackWireDiagnostics {
    fun run(report: (String) -> Unit,
            portable: ((String, ByteArray?, Long, Map<String, String>) -> Map<String, String>)? = null) {
        val http = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()
        try {
            report("catalog: starting")
            val repo = ContentRepository(http)
            val detail = RequestScope.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(25)) {
                repo.detail(repo.home().items.first().id)
            }
            val index = minOf(6, detail.episodes.lastIndex)
            val id = detail.episodes[index]
            report("catalog: ready; sampled episode index=${index + 1}")
            val profile = RequestScope.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(12)) {
                PlaybackDeviceSession.shared.profile(http)
            }
            report("registration: ready")
            val full = linkedMapOf(
                "device_platform" to "android", "os" to "android", "ssmix" to "a",
                "cdid" to profile.values.getValue("cdid"), "channel" to "vivo_8662_64",
                "aid" to "8662", "app_name" to "novelread", "version_code" to "74332", "version_name" to "7.4.3.32",
                "manifest_version_code" to "74332", "update_version_code" to "74332",
                "resolution" to "1920*1080", "dpi" to "280", "device_type" to "PGT-AN10", "device_brand" to "HONOR",
                "language" to "zh", "os_api" to "31", "os_version" to "12", "ac" to "wifi", "host_abi" to "arm64-v8a",
                "dragon_device_type" to "phone", "pv_player" to "74332", "compliance_status" to "0",
                "need_personal_recommend" to "1", "player_so_load" to "1", "is_android_pad_screen" to "0",
                "rom_version" to "V417IR+release-keys", "iid" to profile.values.getValue("iid"),
                "device_id" to profile.values.getValue("device_id"))
            val current = linkedMapOf("aid" to "8662", "app_name" to "novelread", "version_code" to "74532",
                "version_name" to "7.4.5.32", "update_version_code" to "74532", "manifest_version_code" to "74532",
                "os" to "android", "ssmix" to "a", "channel" to "update_64", "device_platform" to "android",
                "device_type" to "25053RT47C", "device_brand" to "Redmi", "os_version" to "16", "os_api" to "36",
                "ac" to "wifi", "language" to "zh", "host_abi" to "arm64-v8a", "iid" to profile.values.getValue("iid"),
                "cdid" to profile.values.getValue("cdid"), "device_id" to profile.values.getValue("device_id"))
            fun post(query: Map<String,String>, path: String, single: Boolean, level: Int, platform: Int, dual: Boolean = false): Request {
                val now = System.currentTimeMillis()
                val biz = JSONObject().put("detail_page_version", 0).put("device_level", level)
                    .put("disable_digg_stat", false).put("need_all_video_definition", true).put("need_mp4_align", false)
                    .put("use_os_player", false).put("use_server_dns", false).put("video_platform", platform)
                val payload = if (single) JSONObject().put("video_id", id).put("biz_param", biz)
                    else JSONObject().put("biz_param", biz.put("disable_video_relate_book", false))
                        .put("mixed_video_id_map", JSONObject().put("1004", org.json.JSONArray().put(id))).put("dr_scene", "preload")
                val out = ByteArrayOutputStream(); GZIPOutputStream(out).use { it.write(payload.toString().toByteArray()) }
                val body = out.toByteArray()
                val host = if (query === current) "reading.snssdk.com" else "api5-normal-sinfonlinea.fqnovel.com"
                val url = "https://$host/novel/player/$path".toHttpUrl().newBuilder()
                    .apply { (query + ("_rticket" to now.toString())).forEach { (k,v) -> addQueryParameter(k,v) } }.build()
                val signed = MobilePlayback.signer.sign(url.toString(), body, profile.values)
                val request = Request.Builder().url(signed.url).header("Accept", "application/json")
                    .header("Content-Encoding", "gzip").header("User-Agent", if (query === current) System.getProperty("http.agent", "okhttp/4.12.0") else
                        "com.phoenix.read/73932 (Linux; U; Android 12; zh_CN_#Hans; PGT-AN10; Build/V417IR;tt-ok/3.12.13.20)")
                if (dual) PlayerSignature().headers(signed.url.toHttpUrl().encodedQuery!!, body,
                    profile.values.getValue("device_id"), now).forEach { (k,v) -> request.header(k,v) }
                signed.headers.forEach { (k,v) -> request.header(k,v) }
                if (dual && profile.cookie.isNotEmpty()) request.header("Cookie", profile.cookie)
                return request.post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            }
            val candidates = mutableListOf<Pair<String, () -> Request>>(
                "existing-preload" to { post(current, "multi_video_model/preload/v1", false, 4, 1024) },
                "current-single" to { post(current, "video_model/v1/", true, 2, 1024) },
                "expanded-single" to { post(full, "video_model/v1/", true, 1, 3) },
                "expanded-single-full-signature" to { post(full, "video_model/v1/", true, 1, 3, true) },
                "expanded-tab" to {
                    val now = System.currentTimeMillis()
                    val values = full + linkedMapOf("video_id" to id, "video_id_type" to "0", "device_level" to "1",
                        "need_all_video_definition" to "1", "need_mp4_align" to "0", "use_os_player" to "0",
                        "video_platform" to "1024", "source" to "0", "from_video_id" to "", "_rticket" to now.toString())
                    val url = "https://api5-normal-sinfonlineb.fqnovel.com/reading/bookapi/video_tab/multi_video_model/v1/".toHttpUrl()
                        .newBuilder().apply { values.forEach { (k,v) -> addQueryParameter(k,v) } }.build()
                    val signed = MobilePlayback.signer.sign(url.toString(), byteArrayOf(), profile.values)
                    Request.Builder().url(signed.url).header("Accept", "application/json")
                        .apply { signed.headers.forEach { (k,v) -> header(k,v) }; removeHeader("x-ss-stub"); removeHeader("Content-Type") }
                        .get().build()
                })
            if (portable != null) {
                candidates.clear() // Existing five variants were already sampled on this connection.
                for (single in listOf(true, false)) candidates += (if (single) "portable-single" else "portable-tab") to {
                    val now = System.currentTimeMillis()
                    val values = full.toMutableMap().apply {
                        put("version_code", "73932"); put("version_name", "7.3.9.32")
                        put("update_version_code", "73932"); put("manifest_version_code", "73932"); put("pv_player", "73932")
                        put("ts", (now / 1000).toString()); put("_rticket", now.toString())
                        if (!single) putAll(mapOf("video_id" to id, "video_id_type" to "0", "device_level" to "1",
                            "need_all_video_definition" to "1", "video_platform" to "1024", "use_os_player" to "0"))
                    }
                    val endpoint = if (single) "https://reading.snssdk.com/novel/player/video_model/v1/"
                        else "https://api5-normal-sinfonlineb.fqnovel.com/reading/bookapi/video_tab/multi_video_model/v1/"
                    val url = endpoint.toHttpUrl().newBuilder().apply { values.forEach { (k,v) -> addQueryParameter(k,v) } }.build()
                    val payload = JSONObject().put("video_id", id).put("content_type", 1).put("biz_param", JSONObject()
                        .put("detail_page_version", 0).put("device_level", 3).put("disable_digg_stat", false)
                        .put("need_all_video_definition", true).put("need_mp4_align", false).put("use_os_player", false)
                        .put("use_server_dns", false).put("video_platform", 1024))
                    val body = if (single) payload.toString().toByteArray() else null
                    val headers = portable(url.toString(), body, now, values)
                    Request.Builder().url(url).header("Accept", "application/json; charset=utf-8,application/x-protobuf")
                        .header("User-Agent", "com.phoenix.read/73932 (Linux; U; Android 12; zh_CN_#Hans; PGT-AN10; Build/V417IR;tt-ok/3.12.13.20)")
                        .header("sdk-version", "2").header("x-xs-from-web", "0").header("x-ss-req-ticket", now.toString())
                        .header("passport-sdk-version", "50561").header("x-tt-request-tag", "t=0;n=0")
                        .header("x-vc-bdturing-sdk-version", "3.7.2.cn").header("x-tt-dt", "")
                        .apply {
                            headers.forEach { (k,v) -> header(k,v) }
                            if (body != null) {
                                header("x-ss-stub", java.security.MessageDigest.getInstance("MD5").digest(body).joinToString("") { "%02X".format(it) })
                                post(body.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                            } else get()
                        }.build()
                }
            }
            for ((name, make) in candidates) {
                report("$name: starting")
                try {
                    RequestScope.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(9)) {
                        RequestScope.execute(http.newCall(make())) { response ->
                            val source = response.body?.source() ?: error("no body")
                            source.request(2 * 1024 * 1024L + 1)
                            val size = source.buffer.size
                            val root = if (size in 1..(2 * 1024 * 1024)) runCatching { JSONObject(source.readUtf8()) }.getOrNull() else null
                            val data = root?.optJSONObject("data")
                            val entries = data?.optJSONObject("video_model_data") ?: data?.optJSONObject("1004") ?: data
                            val model = PlaybackModels.objectValue(data?.opt("video_model")) ?: PlaybackModels.objectValue(entries?.optJSONObject(id)?.opt("video_model"))
                            val variants = model?.let { PlaybackModels.renditions(it).size } ?: 0
                            report("$name: http=${response.code} bytes=$size code=${root?.optInt("code", -1)} model=${model != null} variants=$variants")
                        }
                    }
                } catch (e: Exception) { report("$name: failed ${e.javaClass.simpleName}") }
            }
            report("DONE")
        } catch (e: Exception) { report("SETUP_FAILED ${e.javaClass.simpleName}") }
        finally { http.dispatcher.cancelAll(); http.connectionPool.evictAll() }
    }
}
