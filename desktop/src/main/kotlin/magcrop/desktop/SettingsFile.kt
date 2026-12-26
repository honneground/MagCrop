package magcrop.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import magcrop.ui.TextFile

/** Replaces the file as a whole, so a crash cannot leave half of it. */
class SettingsFile(private val file: File) : TextFile {
    override fun read(): String? = if (file.exists()) file.readText() else null

    override fun write(text: String) {
        Files.createDirectories(file.parentFile.toPath())
        val temporary = File(file.path + ".new")
        temporary.writeText(text)
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
