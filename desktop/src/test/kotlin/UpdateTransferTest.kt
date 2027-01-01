package app.xrayt

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class UpdateTransferTest {
    private val data = ByteArray(4 * 1024 * 1024 + 3) { (it * 31).toByte() }
    private val digest = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    private val asset = UpdateAsset("v1.2.3", "test.apk", data.size.toLong(), digest)

    private fun server(handler: (HttpExchange) -> Unit, test: suspend (String, File) -> Unit) {
        val dir = Files.createTempDirectory("xrayt-transfer-test").toFile()
        val pool = Executors.newFixedThreadPool(4)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = pool
        server.createContext("/") { exchange -> exchange.use(handler) }
        server.start()
        try {
            runBlocking { test("http://127.0.0.1:${server.address.port}/", dir) }
        } finally {
            server.stop(0)
            pool.shutdownNow()
            dir.deleteRecursively()
        }
    }

    private fun HttpExchange.range(): IntRange {
        val (first, last) = requestHeaders.getFirst("Range").removePrefix("bytes=").split("-")
        return first.toInt()..last.toInt()
    }

    private fun HttpExchange.sendRange(limit: Int = Int.MAX_VALUE, beforeBody: () -> Unit = {}) {
        val range = range()
        val length = range.last - range.first + 1
        responseHeaders.set("Content-Range", "bytes ${range.first}-${range.last}/${data.size}")
        sendResponseHeaders(206, length.toLong())
        beforeBody()
        responseBody.write(data, range.first, minOf(length, limit))
    }

    @Test fun githubRateLimitIsDistinctFromAccessDenied() {
        val requests = AtomicInteger()
        server({ exchange ->
            if (requests.incrementAndGet() == 1) exchange.responseHeaders.set("X-RateLimit-Remaining", "0")
            exchange.sendResponseHeaders(403, -1)
        }) { url, _ ->
            for (message in listOf("request limit", "denied access")) {
                val failure = assertFailsWith<UpdateHttpError> { retryNetwork { httpGet(url) {} } }
                assertContains(updateError(failure), message)
            }
            assertEquals(2, requests.get())
        }
    }

    @Test fun downloadsFourRangesConcurrently() {
        val started = CountDownLatch(4)
        val concurrent = AtomicInteger()
        server({ exchange ->
            exchange.sendRange {
                started.countDown()
                if (started.await(3, TimeUnit.SECONDS)) concurrent.incrementAndGet()
            }
        }) { url, dir ->
            val output = dir.resolve("update")
            transferUpdate(url, asset, dir, output) {}
            assertEquals(4, concurrent.get())
            assertContentEquals(data, output.readBytes())
            assertFalse(dir.listFiles()!!.any { it.extension == "part" })
        }
    }

    @Test fun availableWorkersTakeMorePartsWhileFirstIsSlow() {
        val hash = MessageDigest.getInstance("SHA-256")
        repeat(5) { hash.update(data, 0, 4 * 1024 * 1024) }
        val larger = asset.copy(size = 20L * 1024 * 1024, digest = hash.digest().joinToString("") { "%02x".format(it) })
        val fifth = CountDownLatch(1)
        val requests = AtomicInteger()
        val advanced = java.util.concurrent.atomic.AtomicBoolean()
        server({ exchange ->
            val range = exchange.range()
            val length = range.last - range.first + 1
            exchange.responseHeaders.set("Content-Range", "bytes ${range.first}-${range.last}/${larger.size}")
            exchange.sendResponseHeaders(206, length.toLong())
            if (requests.incrementAndGet() == 5) fifth.countDown()
            if (range.first == 0) advanced.set(fifth.await(4, TimeUnit.SECONDS))
            exchange.responseBody.write(data, 0, length)
        }) { url, dir ->
            transferUpdate(url, larger, dir, dir.resolve("update")) {}
            assertTrue(advanced.get())
            assertEquals(5, requests.get())
        }
    }

    @Test fun retriesMissingBytesAfterDisconnectAndServerFailure() {
        val attempts = AtomicInteger()
        val resumed = AtomicInteger()
        server({ exchange ->
            if (exchange.range().first >= data.size / 4) exchange.sendRange()
            else when (attempts.incrementAndGet()) {
                1 -> exchange.sendResponseHeaders(503, -1)
                2 -> exchange.sendRange(131072)
                else -> {
                    resumed.set(exchange.range().first)
                    exchange.sendRange()
                }
            }
        }) { url, dir ->
            val output = dir.resolve("update")
            val samples = mutableListOf<TransferProgress>()
            transferUpdate(url, asset, dir, output) { if (it != null) samples.add(it) }
            assertEquals(131072, resumed.get())
            assertEquals(3, attempts.get())
            assertTrue(samples.any { it.retries > 0 && it.bytesPerSecond > 0 })
            assertContentEquals(data, output.readBytes())
        }
    }

    @Test fun resumesAcrossInvocationsWithoutRequestingCompletedParts() {
        val requests = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        server({ exchange ->
            requests.add(exchange.range().first)
            exchange.sendRange()
        }) { url, dir ->
            val size = data.size / 4
            dir.resolve(".$digest.0.part").writeBytes(data.copyOfRange(0, size))
            dir.resolve(".$digest.1.part").writeBytes(data.copyOfRange(size, size + 117))
            val output = dir.resolve("update")
            transferUpdate(url, asset, dir, output) {}
            assertEquals(listOf(size + 117, data.size / 2, data.size * 3 / 4), requests.sorted())
            assertContentEquals(data, output.readBytes())
        }
    }

    @Test fun fallsBackWhenServerIgnoresRange() {
        val full = AtomicInteger()
        server({ exchange ->
            exchange.sendResponseHeaders(200, data.size.toLong())
            if (exchange.requestHeaders.getFirst("Range") == null) full.incrementAndGet()
            exchange.responseBody.write(data)
        }) { url, dir ->
            val output = dir.resolve("update")
            transferUpdate(url, asset, dir, output) {}
            assertEquals(1, full.get())
            assertContentEquals(data, output.readBytes())
        }
    }

    @Test fun rejectsWrongRangeAndDiscardsCorruptParts() {
        val requests = AtomicInteger()
        server({ exchange ->
            if (requests.incrementAndGet() == 1) {
                exchange.responseHeaders.set("Content-Range", "bytes 7-10/11")
                exchange.sendResponseHeaders(206, -1)
            } else exchange.sendRange()
        }) { url, dir ->
            val output = dir.resolve("update")
            assertFailsWith<IllegalStateException> { transferUpdate(url, asset, dir, output) {} }
            assertEquals(1, requests.get())
            dir.resolve(".$digest.0.part").writeBytes(byteArrayOf(123))
            assertFailsWith<IllegalStateException> { transferUpdate(url, asset, dir, output) {} }
            assertFalse(dir.listFiles()!!.any { it.extension == "part" })
        }
    }

    @Test fun progressReportsThroughputAndRemainingTime() {
        val progress = TransferProgress(1024, 65536, 1024, 0)
        assertTrue(progress.label.contains("1 KiB/s · 1m 3s left"))
        assertEquals(0.015625f, progress.fraction)
    }
}
