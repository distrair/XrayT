package app.xrayt

import kotlinx.coroutines.*
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.*
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

internal class UpdateHttpError(
    val code: Int,
    val retrySeconds: Long? = null,
    val rateLimited: Boolean = code == 429
) : IOException("GitHub returned HTTP $code.") {
    val retryable = code == 408 || code == 429 || code in 500..599
}

internal suspend fun <T> retryNetwork(onRetry: () -> Unit = {}, block: suspend () -> T): T {
    var retries = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        try {
            return block()
        } catch (e: IOException) {
            if (e is UpdateHttpError && !e.retryable) throw e
            if (e is javax.net.ssl.SSLHandshakeException || e is javax.net.ssl.SSLPeerUnverifiedException) throw e
            val wait = (e as? UpdateHttpError)?.retrySeconds ?: (1L shl retries)
            if (retries == 3 || wait > 60) throw e
            retries++
            onRetry()
            delay(wait.coerceAtLeast(1) * 1000)
        }
    }
}

internal fun <T> httpGet(url: String, range: LongRange? = null, read: (HttpURLConnection) -> T): T {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10000
        connection.readTimeout = 30000
        connection.setRequestProperty("User-Agent", "XrayT-Updater")
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (range != null) connection.setRequestProperty("Range", "bytes=${range.first}-${range.last}")
        val code = connection.responseCode
        if (range != null && code == 416) throw NoRanges()
        if (code != 200 && !(range != null && code == 206)) {
            throw UpdateHttpError(
                code,
                connection.getHeaderField("Retry-After")?.toLongOrNull(),
                rateLimited = code == 429 || (code == 403 && connection.getHeaderField("X-RateLimit-Remaining") == "0")
            )
        }
        return read(connection)
    } finally { connection.disconnect() }
}

internal data class TransferProgress(val bytes: Long, val size: Long, val bytesPerSecond: Long, val retries: Int) {
    val fraction get() = bytes.toFloat() / size
    val label: String get() = buildString {
        append("Downloading… ${100 * bytes / size}%")
        if (bytesPerSecond > 0) {
            val seconds = ceil((size - bytes).toDouble() / bytesPerSecond).toLong()
            val speed = if (bytesPerSecond >= 1048576) "%.1f MiB/s".format(bytesPerSecond / 1048576.0)
                else "${(bytesPerSecond / 1024).coerceAtLeast(1)} KiB/s"
            append("\n$speed · ")
            if (seconds >= 60) append("${seconds / 60}m ")
            append("${seconds % 60}s left")
        } else append("\nEstimating time remaining…")
        if (retries > 0) append("\nRetries: $retries")
    }
}

private class NoRanges : Exception()
private const val MAX_PART_SIZE = 4L * 1024 * 1024
private const val WORKERS = 4

// Each file contains a contiguous prefix of its own range. Its length is the
// resume offset, even after process death. The digest isolates replaced assets.
internal suspend fun transferUpdate(
    url: String, asset: UpdateAsset, directory: File, destination: File,
    progress: (TransferProgress?) -> Unit
) = withContext(Dispatchers.IO) {
    val lock = directory.resolve(".${asset.digest}.lock")
    FileChannel.open(lock.toPath(), CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
        checkNotNull(channel.tryLock()) { "This update is already downloading." }.use {
            Transfer(url, asset, directory).run(destination, progress)
        }
    }
}

private class Transfer(val url: String, val asset: UpdateAsset, directory: File) {
    private val count = if (asset.size < MAX_PART_SIZE) 1
        else maxOf(WORKERS, ((asset.size + MAX_PART_SIZE - 1) / MAX_PART_SIZE).toInt())
    private val parts = List(count) { directory.resolve(".${asset.digest}.$it.part") }
    private val ranges = List(count) { i -> asset.size * i / count until asset.size * (i + 1) / count }
    private val bytes = AtomicLong()
    private val retries = AtomicInteger()

    suspend fun run(destination: File, progress: (TransferProgress?) -> Unit) = coroutineScope {
        val missing = parts.indices.filter { i ->
            val length = ranges[i].last - ranges[i].first + 1
            if (parts[i].length() > length) Files.delete(parts[i].toPath())
            bytes.addAndGet(parts[i].length())
            parts[i].length() < length
        }
        if (missing.isNotEmpty()) {
            val ticker = launch(start = CoroutineStart.UNDISPATCHED) { report(progress) }
            try {
                download(missing)
            } catch (_: NoRanges) {
                parts.forEach { Files.deleteIfExists(it.toPath()) }
                retryNetwork({ retries.incrementAndGet() }) {
                    bytes.set(0)
                    Files.deleteIfExists(parts.first().toPath())
                    val job = currentCoroutineContext().job
                    httpGet(url) { receive(it, parts.first(), asset.size, job) }
                }
            } finally {
                ticker.cancelAndJoin()
            }
        }
        progress(null)
        assemble(destination, currentCoroutineContext().job)
    }

    private suspend fun report(progress: (TransferProgress) -> Unit) {
        var last = bytes.get()
        var time = System.nanoTime()
        var rate = 0.0
        var idle = 0
        progress(TransferProgress(last, asset.size, 0, 0))
        while (true) {
            delay(500)
            val now = System.nanoTime()
            val current = bytes.get()
            val sample = (current - last).coerceAtLeast(0) * 1e9 / (now - time)
            idle = if (current == last) idle + 1 else 0
            rate = when {
                idle >= 4 -> 0.0
                rate == 0.0 || current < last -> sample
                else -> rate * 0.65 + sample * 0.35
            }
            progress(TransferProgress(current, asset.size, rate.toLong(), retries.get()))
            last = current
            time = now
        }
    }

    private suspend fun download(missing: List<Int>) = coroutineScope {
        // Wait for the first 206 headers, then reuse the resolved release URL
        // for the other workers. Retries go through GitHub for a fresh redirect.
        val next = AtomicInteger(1)
        val startedAt = System.nanoTime()
        suspend fun worker(source: String) {
            while (true) {
                val index = missing.getOrNull(next.getAndIncrement()) ?: return
                // Avoid keeping a short-lived GitHub redirect across long downloads.
                fetch(index, if (System.nanoTime() - startedAt < 120_000_000_000L) source else url)
            }
        }
        var source: String? = null
        fetch(missing.first(), url) { resolved ->
            if (source == null) {
                source = resolved
                repeat(minOf(WORKERS, missing.size) - 1) { launch { worker(resolved) } }
            }
        }
        worker(source ?: url)
    }

    private suspend fun fetch(index: Int, initialUrl: String, onAccepted: (String) -> Unit = {}) {
        val file = parts[index]
        val range = ranges[index]
        var source = initialUrl
        retryNetwork({
            retries.incrementAndGet()
            source = url
        }) {
            val start = range.first + file.length()
            if (start > range.last) return@retryNetwork
            val job = currentCoroutineContext().job
            httpGet(source, start..range.last) { connection ->
                if (connection.responseCode == 200) throw NoRanges()
                val expected = "bytes $start-${range.last}/${asset.size}"
                check(connection.getHeaderField("Content-Range") == expected) { "Unexpected download range." }
                onAccepted(connection.url.toString())
                receive(connection, file, range.last - start + 1, job)
            }
        }
    }

    private fun receive(connection: HttpURLConnection, file: File, remaining: Long, job: Job) {
        val buffer = ByteArray(65536)
        var left = remaining
        connection.inputStream.use { input ->
            Files.newOutputStream(file.toPath(), CREATE, APPEND, NOFOLLOW_LINKS).buffered(buffer.size).use { output ->
                while (left > 0) {
                    job.ensureActive()
                    val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (n < 0) throw EOFException("Download interrupted. Try again to resume.")
                    output.write(buffer, 0, n)
                    bytes.addAndGet(n.toLong())
                    left -= n
                }
                check(input.read() == -1) { "Unexpected download size." }
            }
        }
    }

    private fun assemble(destination: File, job: Job) {
        val files = parts.filter { it.exists() }.iterator()
        val inputs = object : java.util.Enumeration<InputStream> {
            override fun hasMoreElements() = files.hasNext()
            override fun nextElement() = files.next().inputStream()
        }
        try {
            SequenceInputStream(inputs).use { input ->
                destination.outputStream().use { output -> copyUpdate(input, output, asset) { job.ensureActive() } }
            }
        } catch (e: IllegalStateException) {
            if (e !is CancellationException) parts.forEach { it.delete() }
            throw e
        }
        parts.forEach { it.delete() }
    }
}
