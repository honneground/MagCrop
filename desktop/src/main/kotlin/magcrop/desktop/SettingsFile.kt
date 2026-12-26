package magcrop.desktop

import java.io.File
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import magcrop.ui.TextFile

/** Replaces the file as a whole, so a crash cannot leave half of it. */
class SettingsFile(private val file: File) : TextFile {
    // Unlike File.readText, this does not keep another window from replacing the file meanwhile.
    override fun read(): String? = if (file.exists()) Files.readString(file.toPath()) else null

    override fun write(text: String) {
        Files.createDirectories(file.parentFile.toPath())
        val temporary = File(file.path + ".new")
        temporary.writeText(text)
        // On Windows, a virus scanner or another reader can keep the file from being replaced for a moment.
        repeat(ATTEMPTS - 1) {
            try {
                return replaceWith(temporary)
            } catch (_: AccessDeniedException) {
                Thread.sleep(PAUSE_MILLIS)
            }
        }
        replaceWith(temporary)
    }

    private fun replaceWith(other: File) {
        Files.move(other.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        const val ATTEMPTS = 20
        const val PAUSE_MILLIS = 50L
    }
}
