package app.xrayt

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.test.*

class UpdatesTest {
    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val release = JSONObject("""{
        "tag_name":"v4.10.0","draft":false,"prerelease":false,
        "assets":[
            {"name":"XrayT-v4.10.0.apk","size":3,"digest":"sha256:$digest"},
            {"name":"../XrayT-v4.10.0.apk"},
            {"name":"xrayt-linux-x64.tar.gz","size":3,"digest":"sha256:$digest"},
            {"name":"xrayt-linux-arm64.tar.gz","size":3,"digest":"sha256:$digest"}
        ]
    }""")
    private fun apk(current: String) = availableUpdates(release, current) { listOf("XrayT-$it.apk") }

    @Test fun actionableFailuresHideNetworkAndParserDetails() {
        val offline = updateError(java.net.UnknownHostException("api.github.com"))
        assertContains(offline, "Check your internet connection")
        assertFalse(offline.contains("api.github.com"))
        assertContains(updateError(java.net.ConnectException()), "connection")
        assertContains(updateError(java.net.SocketTimeoutException()), "too long")
        assertContains(updateError(javax.net.ssl.SSLHandshakeException("internal")), "secure connection")
        assertContains(updateError(org.json.JSONException("raw response")), "release information")
        assertContains(updateError(UpdateHttpError(429)), "request limit")
        assertContains(updateError(UpdateHttpError(503)), "temporarily unavailable")
        assertContains(updateError(UpdateHttpError(404)), "release or file")
        assertEquals("Update failed. Try again.", updateError(java.io.IOException("api.github.com")))
        assertEquals("Download verification failed.", updateError(IllegalStateException("Download verification failed.")))
    }

    @Test fun onlyNewStableCompatibleVersions() {
        assertEquals("XrayT-v4.10.0.apk", apk("v4.9.9").single().name)
        assertTrue(apk("v4.10.0").isEmpty())
        assertTrue(apk("v5.0.0").isEmpty())
        assertTrue(availableUpdates(release, "v4.1.0", ::linuxAssets).single().name.endsWith(".tar.gz"))
        release.put("prerelease", true)
        assertFails { apk("v4.1.0") }
        release.put("prerelease", false).put("tag_name", "../../v5.0.0")
        assertFails { apk("v4.1.0") }
    }

    @Test fun nativePackageUsesOnlyInstalledFormat() {
        for ((format, suffix) in mapOf("archlinux" to ".pkg.tar.zst", "deb" to ".deb", "rpm" to ".rpm")) {
            val pkg = NativePackage(format, "v4.0.1", null)
            assertTrue(pkg.assets("v4.10.0").single().endsWith(suffix))
        }
    }

    @Test fun signatureBindsDigestAndPackageName() {
        val pair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val key = java.util.Base64.getEncoder().encodeToString(pair.public.encoded)
        val asset = UpdateAsset("v4.10.0", "xrayt_4.10.0-1_amd64.deb", 3, digest)
        val signer = java.security.Signature.getInstance("Ed25519")
        signer.initSign(pair.private)
        signer.update("$digest  ${asset.name}\n".toByteArray())
        val signature = signer.sign()
        verifySignature(key, asset, signature)
        assertFails { verifySignature(key, asset.copy(name = "other.deb"), signature) }
        assertFails { verifySignature(key, asset.copy(digest = "0".repeat(64)), signature) }
    }

    @Test fun verifyBeforeOpening() {
        val asset = apk("v4.9.0").single()
        fun download(body: String): String {
            val out = ByteArrayOutputStream()
            copyUpdate(body.byteInputStream(), out, asset) {}
            return out.toString("UTF-8")
        }
        assertEquals("abc", download("abc"))
        for (invalid in listOf("ab", "abd", "abcd")) assertFails { download(invalid) }
        release.getJSONArray("assets").getJSONObject(0).remove("digest")
        assertFails { apk("v4.9.0") }
    }
}
