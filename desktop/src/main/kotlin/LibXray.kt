package libXray

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

internal interface NativeApi : Library {
    fun CGoInvoke(request: String): Pointer?
    fun CGoFree(value: Pointer)
}

object LibXray {
    const val LibXrayAPIVersion = 3
    private val api by lazy {
        val adjacent = java.io.File(LibXray::class.java.protectionDomain.codeSource.location.toURI()).parentFile.resolve("libXray.so")
        Native.load(if (adjacent.isFile) adjacent.absolutePath else "Xray", NativeApi::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
    }
    fun invoke(request: String): String {
        val result = api.CGoInvoke(request) ?: error("No libXray response")
        return try { result.getString(0, "UTF-8") } finally { api.CGoFree(result) }
    }
}
