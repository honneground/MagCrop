package magcrop.desktop

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import magcrop.ui.InstallException
import magcrop.ui.InstallFailure
import magcrop.ui.InstallStep
import magcrop.ui.UpdateDownload
import magcrop.ui.UpdateSource
import magcrop.ui.parseRelease
import magcrop.ui.parseReleaseAddress
import magcrop.ui.readableNotes

class UpdateDownloadTest {
    private val folder: File = Files.createTempDirectory("magcrop-update-test").toFile()
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val content = Random(1).nextBytes(500_000)
    private val name = "MagCrop-9.0.0.apk"
    private val files = mutableMapOf<String, ByteArray>()
    private val requests = mutableListOf<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            synchronized(requests) { requests += exchange.requestURI.path.substringAfterLast('/') + range?.let { " $it" }.orEmpty() }
            val file = files[exchange.requestURI.path]
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            when {
                file == null -> exchange.sendResponseHeaders(404, -1)
                from >= file.size -> exchange.sendResponseHeaders(416, -1)
                else -> {
                    exchange.sendResponseHeaders(if (range == null) 200 else 206, (file.size - from).toLong())
                    exchange.responseBody.write(file, from, file.size - from)
                }
            }
            exchange.close()
        }
        start()
    }
    private val address = "http://127.0.0.1:${server.address.port}"
    private val download = UpdateDownload(folder, UpdateSource("$address/latest", address, Base64.getEncoder().encodeToString(keys.public.encoded)))

    @AfterTest
    fun cleanUp() {
        server.stop(0)
        folder.deleteRecursively()
    }

    private fun publish(sums: String = "${sha256(content)}  $name\n", signed: String = sums) {
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(keys.private)
            update(signed.toByteArray())
            sign()
        }
        files["/v9.0.0/$name"] = content
        files["/v9.0.0/SHA256SUMS.txt"] = sums.toByteArray()
        files["/v9.0.0/SHA256SUMS.txt.sig"] = Base64.getEncoder().encode(signature)
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun fetch(steps: MutableList<InstallStep> = mutableListOf()) = runBlocking { download.fetch("9.0.0", name) { steps += it } }

    private fun failure() = assertFailsWith<InstallException> { fetch() }.reason

    @Test
    fun `a signed file arrives and is not loaded twice`() {
        publish()
        File(folder, "MagCrop-8.0.0.apk").writeText("old")
        val steps = mutableListOf<InstallStep>()
        assertContentEquals(content, fetch(steps).readBytes())
        assertEquals(InstallStep.Downloading(0, 500_000), steps.first())
        assertEquals(InstallStep.Verifying, steps.last())
        assertEquals(listOf(name), folder.list()?.toList())
        fetch()
        assertEquals(1, requests.count { it.startsWith(name) })
    }

    @Test
    fun `an interrupted download goes on`() {
        publish()
        val part = File(folder, "$name.part")
        part.writeBytes(content.copyOf(200_000))
        assertContentEquals(content, fetch().readBytes())
        assertEquals("$name bytes=200000-", requests.last())
        // Interrupted right after the last byte.
        File(folder, name).renameTo(part)
        assertContentEquals(content, fetch().readBytes())
    }

    @Test
    fun `files without a valid signature are refused`() {
        publish(signed = "something else")
        assertEquals(InstallFailure.UNTRUSTED, failure())
        // A valid list of another version
        publish(sums = "${sha256(content)}  MagCrop-8.0.0.apk\n")
        assertEquals(InstallFailure.UNTRUSTED, failure())
        assertEquals(0, requests.count { it.startsWith(name) })
        // A changed file
        publish(sums = "${sha256(byteArrayOf(1))}  $name\n")
        assertEquals(InstallFailure.UNTRUSTED, failure())
        assertFalse(File(folder, "$name.part").exists())
        assertFalse(File(folder, name).exists())
    }

    @Test
    fun `a missing release is no download`() {
        assertEquals(InstallFailure.DOWNLOAD, failure())
    }

    @Test
    fun `the newest release is read from GitHub's answer`() {
        files["/latest"] = """{"tag_name":"v9.0.0","published_at":"2026-12-27T10:00:00Z","body":"Hi\r\n\r\n**New since 8**\r\n- **One** [link](https://example.com)\r\n\r\n**Known limitations**\r\n- Two"}""".toByteArray()
        val release = runBlocking { download.findNewest() }
        assertEquals("9.0.0", release.version)
        assertEquals("2026-12-27", release.date)
        assertEquals("• One link", release.notes)
        assertFailsWith<java.io.IOException> { parseRelease("""{"tag_name":"../9"}""") }
        assertFailsWith<java.io.IOException> { parseRelease("<html>") }
        assertEquals("All of it", readableNotes("All of **it**"))
    }

    @Test
    fun `only addresses of MagCrop releases are accepted`() {
        val releases = "https://github.com/honneground/MagCrop/releases"
        assertEquals("0.14.1", parseReleaseAddress("$releases/tag/v0.14.1")?.version)
        assertNull(parseReleaseAddress(null))
        assertNull(parseReleaseAddress(releases))
        assertNull(parseReleaseAddress("$releases/tag/v0.14.1/../../evil"))
        assertNull(parseReleaseAddress("https://example.com/honneground/MagCrop/releases/tag/v9.0.0"))
    }
}
