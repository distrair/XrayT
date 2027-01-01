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
