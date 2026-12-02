package com.hongguotv.core

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.After
import org.junit.Test

class PortablePlaybackTest {
    private val previous = PortablePlayback.signer
    private val device = mapOf("device_id" to "1234567890123456789", "iid" to "2234567890123456789", "cdid" to "fixture")
    private val signing = PlaybackHeaderSigner { _, body, _, values ->
        assertNull(body)
        assertEquals(device.getValue("device_id"), values.getValue("device_id"))
        listOf("x-gorgon", "x-khronos", "x-ladon", "x-argus", "x-helios", "x-medusa").associateWith { "fixture" }
    }
    @After fun restore() { PortablePlayback.signer = previous }
    @Test fun requestUsesExactSignedGetAndNoPostHeaders() {
        val request = PortablePlayback.request("123", device, 1800000000000L, signing)
        assertEquals("GET", request.method)
        assertEquals("123", request.url.queryParameter("video_id"))
        assertEquals("73932", request.url.queryParameter("pv_player"))
        assertEquals("1800000000", request.url.queryParameter("ts"))
        assertNull(request.body); assertNull(request.header("Content-Encoding")); assertNull(request.header("Content-Type"))
        assertEquals("fixture", request.header("x-medusa"))
        assertNull(request.header("Cookie"))
    }
    private fun client(body: String, status: Int = 200, retryAfter: String? = null) =
        OkHttpClient.Builder().addInterceptor { chain -> Response.Builder().request(chain.request())
            .protocol(Protocol.HTTP_1_1).code(status).message("fixture").body(body.toResponseBody())
            .apply { retryAfter?.let { header("Retry-After", it) } }.build() }.build()
    @Test fun acceptsOnlyTheRequestedEpisode() {
        PortablePlayback.signer = signing
        val body = """{"code":0,"data":{"123":{"video_model":{"video_list":[{"codec_type":"h264","main_url":"https://example.org/video.mp4","vwidth":720,"vheight":1280}]}}}}"""
        assertEquals(1, PortablePlayback.ladder("123", device, client(body), 1800000000000L) { true }.renditions.size)
        assertThrows(PlaybackSourceException::class.java) {
            PortablePlayback.ladder("124", device, client(body), 1800000000000L) { true }
        }
    }
    @Test fun emptyBackoffAndHttpDenialKeepTheirMeaning() {
        PortablePlayback.signer = signing
        assertThrows(EmptyPlaybackResponseException::class.java) { PortablePlayback.ladder("123", device, client(""), 1800000000000L) { true } }
        assertThrows(PlaybackServiceBackoffException::class.java) { PortablePlayback.ladder("123", device, client("", retryAfter = "30"), 1800000000000L) { true } }
        val denied = assertThrows(PlaybackSourceException::class.java) { PortablePlayback.ladder("123", device, client("", status = 403), 1800000000000L) { true } }
        assertEquals(403, denied.upstreamCode)
    }
    @Test fun incompleteSignatureCannotBeSent() {
        assertThrows(java.io.IOException::class.java) {
            PortablePlayback.request("123", device, 1800000000000L, PlaybackHeaderSigner { _, _, _, _ -> mapOf("x-medusa" to "incomplete") })
        }
    }
}
