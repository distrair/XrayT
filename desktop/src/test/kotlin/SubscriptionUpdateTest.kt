package app.xrayt

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Base64
import kotlin.test.*

class SubscriptionUpdateTest {
    private val raw = """{"remarks":"Paris","outbounds":[{"protocol":"freedom","tag":"direct"},{"protocol":"vless","tag":"proxy"}]}"""

    @Test fun subscriptionAcceptHeader() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/subscription") { request ->
            val response = when (request.requestHeaders.getFirst("Accept")) {
                "*/*" -> "[$raw]"
                "application/json" -> raw.replace("Paris", "London")
                else -> """{"remarks":"Browser landing page"}"""
            }
            val data = response.toByteArray()
            request.sendResponseHeaders(200, data.size.toLong())
            request.responseBody.use { it.write(data) }
        }
        server.start()
        try {
            val sub = Subscription(url = "http://127.0.0.1:${server.address.port}/subscription")
            assertEquals("Paris", configName(Fetcher.fetch(sub).single()))
            assertEquals("London", configName(Fetcher.fetch(sub.copy(extraHeaders = "Accept: application/json")).single()))
        } finally {
            server.stop(0)
        }
    }

    @Test fun downloadSecondSubscription() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val responses = mapOf(
            "/single" to raw,
            "/list" to """[{"remarks":"Notice"},$raw]""",
            "/encoded" to Base64.getEncoder().encodeToString("[$raw]".toByteArray()),
            "/empty" to "[]",
            "/blank" to " ",
            "/notice" to """{"remarks":"Notice"}""",
            "/direct" to """[{"outbounds":[{"protocol":"freedom"}]}]"""
        )
        for ((path, body) in responses) {
            server.createContext(path) { request ->
                val data = body.toByteArray()
                request.sendResponseHeaders(200, data.size.toLong())
                request.responseBody.use { it.write(data) }
            }
        }
        server.start()
        try {
            val first = Subscription(name = "First")
            val second = Subscription(name = "Second", configs = listOf(raw))
            fun download(path: String) = Fetcher.fetch(second.copy(url = "http://127.0.0.1:${server.address.port}$path"))
            for (path in listOf("/single", "/list", "/encoded")) {
                val configs = download(path)
                val index = configs.indices.single { hasConnectionData(configs[it]) }
                assertEquals("Paris", configName(configs[index]))
                val prefs = Preferences(listOf(first, second.copy(configs = configs)), second.id, index)
                assertEquals("vless", prefs.profile().getJSONArray("Outbounds").getJSONObject(0).getString("protocol"))
            }
            for (path in listOf("/empty", "/blank", "/notice", "/direct")) {
                assertFailsWith<IllegalStateException>(path) { download(path) }
            }
        } finally {
            server.stop(0)
        }
    }
}
