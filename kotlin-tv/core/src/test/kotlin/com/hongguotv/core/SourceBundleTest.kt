package com.hongguotv.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature

class SourceBundleTest {
    companion object { private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    private val config = """{"schema":1,"query":{"version_code":"99999","ts":"@epoch_seconds"},"headers":{"sdk-version":"3"}}""".toByteArray()
    private val script = "module.exports.sign=function(){}".toByteArray()
    @Test fun shippedAssetsAndPublishedReleaseHaveTheSameValidSignature() {
        val base = java.io.File("../mobile/src/main/assets")
        val bytes = java.io.File(base,"content-source/manifest.json").readBytes()
        val signature = java.io.File(base,"content-source/manifest.sig").readBytes()
        val manifest = SourceBundleManifest.verify(bytes,signature,java.io.File(base,"content-source/public-key.der").readBytes(),25)
        val config = java.io.File(base,"content-source/config.json").readBytes()
        val script = java.io.File(base,"playback-portable-sign.js").readBytes()
        manifest.verifyFiles(config,script)
        val repo = java.io.File("../..")
        assertArrayEquals(bytes,java.io.File(repo,"content-source/stable/manifest.json").readBytes())
        manifest.verifyFiles(java.io.File(repo,manifest.configPath).readBytes(), java.io.File(repo,manifest.scriptPath).readBytes())
    }
    private fun document() = JSONObject().put("schema", 1).put("versionCode", 42).put("versionName", "fixture").put("minAppCode",25)
        .put("config", "content-source/releases/42/config.json").put("script", "content-source/releases/42/signer.js")
        .put("configSha256", SourceBundleManifest.hash(config)).put("scriptSha256", SourceBundleManifest.hash(script))
    private fun signed(root: JSONObject = document(), app: Int = 25): SourceBundleManifest {
        val bytes = root.toString().toByteArray()
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(keys.private); update(bytes); sign() }
        return SourceBundleManifest.verify(bytes, sig, keys.public.encoded, app)
    }
    @Test fun validPublisherSignatureAndBothFileHashesRequired() {
        signed().verifyFiles(config, script)
        assertThrows(IllegalArgumentException::class.java) { signed().verifyFiles(config, script + byteArrayOf(1)) }
        assertThrows(IllegalArgumentException::class.java) { signed().verifyFiles(config + byteArrayOf(32), script) }
    }
    @Test fun changedManifestAndDifferentPublisherAreRejected() {
        val bytes = document().toString().toByteArray()
        val signature = Signature.getInstance("SHA256withRSA").run { initSign(keys.private); update(bytes); sign() }
        assertThrows(IllegalArgumentException::class.java) { SourceBundleManifest.verify(bytes + byteArrayOf(32), signature, keys.public.encoded,25) }
        val stranger = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertThrows(IllegalArgumentException::class.java) { SourceBundleManifest.verify(bytes, signature, stranger.public.encoded,25) }
    }
    @Test fun futureNativeRequirementsAndPathTraversalAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { signed(document().put("minAppCode",26)) }
        assertThrows(IllegalArgumentException::class.java) { signed(document().put("script","content-source/releases/42/../../bad.js")) }
        assertThrows(IllegalArgumentException::class.java) { signed(document().put("config","https://example.com/config.json")) }
    }
    @Test fun unsignedEndpointAndSensitiveHeaderChangesAreRejectedByProfile() {
        listOf("http://api.fqnovel.com/a", "https://example.com/a", "https://a.fqnovel.com:444/a", "https://a.fqnovel.com/?secret=yes").forEach { endpoint ->
            assertThrows(IllegalArgumentException::class.java) { PlaybackSourceProfile.parse(JSONObject().put("schema",1).put("endpoint",endpoint).toString().toByteArray()) }
        }
        assertThrows(IllegalArgumentException::class.java) { PlaybackSourceProfile.parse("""{"schema":1,"headers":{"Cookie":"secret"}}""".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { PlaybackSourceProfile.parse("""{"schema":1,"query":{"a":"@unknown"}}""".toByteArray()) }
    }
    @Test fun updatedWireProfileIsSignedAndSentAsOneRequest() {
        val device = mapOf("device_id" to "123", "iid" to "456", "cdid" to "fixture")
        val profile = PlaybackSourceProfile.parse(config)
        val signing = PlaybackHeaderSigner { url, _, _, values ->
            assertEquals("99999", values["version_code"])
            assertTrue(url.contains("version_code=99999"))
            listOf("x-gorgon","x-khronos","x-ladon","x-argus","x-helios","x-medusa").associateWith { "fixture" }
        }
        val request = PortablePlayback.request("42",device,1800000000000L,signing,profile)
        assertEquals("99999",request.url.queryParameter("version_code"))
        assertEquals("1800000000",request.url.queryParameter("ts"))
        assertEquals("3",request.header("sdk-version"))
        assertNull(request.header("Cookie"))
    }
}
