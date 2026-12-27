package magcrop.ui

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Where new versions come from, and the RSA key that signs them, as X.509 in Base64. Only tests use other values. */
class UpdateSource(
    val latest: String = "https://api.github.com/repos/honneground/MagCrop/releases/latest",
    val downloads: String = "$PROJECT_PAGE/releases/download",
    val publicKey: String = RELEASE_KEY,
) {
    companion object {
        /** Reads the three values from the lines of a file. */
        fun read(file: File) = file.readLines().let { UpdateSource(it[0], it[1], it[2]) }
    }
}

/**
 * Finds the newest release and fetches its files into [directory], which holds nothing else.
 *
 * The list of checksums has to carry the signature of the project, and a file has to match the list.
 */
class UpdateDownload(private val directory: File, private val source: UpdateSource) {
    fun file(name: String) = File(directory, name)

    fun clear() {
        directory.deleteRecursively()
    }

    suspend fun findNewest(): Release = withContext(Dispatchers.IO) {
        val answer = open(source.latest, accept = listOf(FORBIDDEN, TOO_MANY_REQUESTS))
        val body = answer.use { if (it.responseCode < 300) it.inputStream.readAtMost(MAX_ANSWER).decodeToString() else null }
        // GitHub counts these questions of everybody behind the same address, but not visits to its pages.
        if (body != null) parseRelease(body) else findNewestPage()
    }

    /** The page of the latest release redirects to an address that ends with the version. */
    private fun findNewestPage(): Release = open("$PROJECT_PAGE/releases/latest", follow = false).use {
        parseReleaseAddress(it.getHeaderField("Location")) ?: throw IOException("Unexpected answer from GitHub, code ${it.responseCode}")
    }

    /** Throws an [InstallException]. */
    suspend fun fetch(version: String, name: String, onStep: (InstallStep) -> Unit): File = withContext(Dispatchers.IO) {
        try {
            val address = "${source.downloads}/v$version"
            val sums = open("$address/$SUMS").use { it.inputStream.readAtMost(MAX_LIST) }
            val signature = open("$address/$SUMS.sig").use { it.inputStream.readAtMost(MAX_LIST) }
            if (!isSigned(sums, signature)) throw InstallException(InstallFailure.UNTRUSTED)
            // The name holds the version, so an older list with its own valid signature does not get through.
            val expected = findChecksum(sums.decodeToString(), name) ?: throw InstallException(InstallFailure.UNTRUSTED)

            Files(directory, name).run {
                if (whole.isFile && sha256(whole) == expected) return@withContext whole
                download("$address/$name", part, onStep)
                onStep(InstallStep.Verifying)
                if (sha256(part) != expected) {
                    part.delete()
                    throw InstallException(InstallFailure.UNTRUSTED)
                }
                whole.delete()
                if (!part.renameTo(whole)) throw IOException("Cannot rename $part")
                whole
            }
        } catch (e: IOException) {
            throw InstallException(InstallFailure.DOWNLOAD, e)
        }
    }

    /** A file, and the part of it that has arrived so far. Removes the files of other versions. */
    private class Files(directory: File, name: String) {
        val whole = File(directory, name)
        val part = File(directory, "$name.part")

        init {
            directory.mkdirs()
            for (other in directory.listFiles().orEmpty()) if (other != whole && other != part) other.deleteRecursively()
        }
    }

    /** Adds to what an interrupted download has left in [part], if the server goes along with that. */
    private suspend fun download(url: String, part: File, onStep: (InstallStep) -> Unit) {
        val before = part.length()
        open(url, from = before, accept = if (before > 0) listOf(RANGE_NOT_SATISFIABLE) else emptyList()).use { connection ->
            // The part may be complete already.
            if (connection.responseCode == RANGE_NOT_SATISFIABLE) return
            val goesOn = connection.responseCode == HttpURLConnection.HTTP_PARTIAL
            var done = if (goesOn) before else 0
            val total = connection.getHeaderField("Content-Length")?.toLongOrNull()?.let { it + done } ?: 0
            onStep(InstallStep.Downloading(done, total))
            FileOutputStream(part, goesOn).use { output ->
                val input = connection.inputStream
                val buffer = ByteArray(64 * 1024)
                var shown = System.nanoTime()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    done += count
                    if (System.nanoTime() - shown > REPORT_NANOS) {
                        shown = System.nanoTime()
                        onStep(InstallStep.Downloading(done, total))
                    }
                }
            }
            // A connection that breaks may look like the end of the file.
            if (done < total) throw IOException("Only $done of $total bytes")
        }
    }

    /** Sends nothing but the name of the app. Fails for any status that means no success and is not in [accept]. */
    private fun open(url: String, from: Long = 0, accept: List<Int> = emptyList(), follow: Boolean = true): HttpURLConnection {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.useCaches = false
        connection.instanceFollowRedirects = follow
        // By default, Android would send the model of the device.
        connection.setRequestProperty("User-Agent", "MagCrop")
        // A compressed answer would have another length than the file.
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (from > 0) connection.setRequestProperty("Range", "bytes=$from-")
        val status = connection.responseCode
        if (status in 200..299 || !follow && status in 300..399 || status in accept) return connection
        connection.disconnect()
        throw IOException("Status $status for $url")
    }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T = try {
        block(this)
    } finally {
        disconnect()
    }

    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val bytes = ByteArray(limit + 1)
        var size = 0
        while (size < bytes.size) {
            val count = read(bytes, size, bytes.size - size)
            if (count < 0) return bytes.copyOf(size)
            size += count
        }
        throw IOException("Longer than $limit bytes")
    }

    private fun isSigned(content: ByteArray, signature: ByteArray): Boolean = try {
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(source.publicKey)))
        Signature.getInstance("SHA256withRSA").run {
            initVerify(key)
            update(content)
            verify(Base64.getDecoder().decode(signature.decodeToString().trim()))
        }
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val SUMS = "SHA256SUMS.txt"
        const val MAX_LIST = 64 * 1024
        const val MAX_ANSWER = 1024 * 1024
        const val REPORT_NANOS = 80_000_000
        const val FORBIDDEN = 403
        const val RANGE_NOT_SATISFIABLE = 416
        const val TOO_MANY_REQUESTS = 429
    }
}

private val versionPattern = Regex("""\d+(?:\.\d+)*""")

/** Reads what GitHub says about a release. */
fun parseRelease(json: String): Release = try {
    val fields = Json.parseToJsonElement(json).jsonObject
    fun text(name: String) = fields[name]?.jsonPrimitive?.contentOrNull.orEmpty()
    val version = text("tag_name").removePrefix("v")
    if (!versionPattern.matches(version)) throw IOException("Not a version: $version")
    Release(version, readableNotes(text("body")), text("published_at").take(10).takeIf { Regex("""\d{4}-\d\d-\d\d""").matches(it) }.orEmpty())
} catch (e: IllegalArgumentException) {
    throw IOException("Not a release", e)
}

/** Null unless this is the address of a MagCrop release. */
fun parseReleaseAddress(address: String?): Release? =
    address?.removePrefix("$PROJECT_PAGE/releases/tag/v")?.takeIf { it != address && versionPattern.matches(it) }?.let { Release(it) }

/** The section about what is new, or everything if there is none, without Markdown. */
fun readableNotes(markdown: String): String {
    val heading = Regex("""#{1,6}\s.*|\*\*[^*]+\*\*""")
    val lines = markdown.replace("\r\n", "\n").split('\n')
    val start = lines.indexOfFirst { heading.matches(it) && Regex("""\bnew\b""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
    val wanted = if (start < 0) lines else lines.drop(start + 1).takeWhile { !heading.matches(it) }
    return wanted.joinToString("\n") {
        it.replace(Regex("""^#{1,6}\s+"""), "")
            .replace(Regex("""^(\s*)[-*]\s+"""), "$1• ")
            .replace(Regex("""\[([^]]+)]\([^)]+\)"""), "$1")
            .replace("**", "").replace("`", "")
    }.trim()
}

internal fun findChecksum(sums: String, name: String): String? = sums.lineSequence()
    .map { it.trim().split(Regex("\\s+\\*?"), limit = 2) }
    .firstOrNull { it.size == 2 && it[1] == name }?.first()
    ?.takeIf { Regex("[0-9a-f]{64}").matches(it) }

/** The public half of the key that signs the Android app and the list of checksums of each release. */
private const val RELEASE_KEY =
    "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAyiGU/0+xjwaZXyHgsbLbW1Dj0lT9fRxLKQSe0h2Kon6lyiFVH3YZwpx+zmWnHSIg9D" +
        "H6IEQAACQOCnhfB5Z+Rr5yKEzyLJVQdRUb0Ufie8NCTZFl9PHXYpCBy+ojrA3pBcqRIeXFEbnbZeugbp1uk9x+Dl7qKLcJKxkYi3g419U620RW" +
        "sVoOfW7LyBhLTiWcJsbsYAylVZZXtwQ7aBXbMpLsk3OqhwHE0veoH+w2FXSYHzIMSKNxigSq9q0jxRA8pAEfiiliegdFM75U9DJFfoAokCqbyk" +
        "ddUYiiXaxR+7d+PP+vA3VUVvga4ztstStAwt5rE2QZoRu8GQ16GBIu3wIDAQAB"
