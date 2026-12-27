package magcrop.desktop

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import magcrop.ui.InstallException
import magcrop.ui.InstallFailure
import magcrop.ui.InstallStep
import magcrop.ui.UpdateDownload
import magcrop.ui.UpdateSource
import magcrop.ui.Updater

/**
 * Replaces the portable version for Windows, the only one that is published. Everywhere else, only the download page is offered.
 *
 * A running program cannot be replaced, so a small script waits until it has closed. The script swaps the old version for the new
 * one, brings the old one back if that fails, and starts it.
 */
class DesktopUpdater(override val version: String, private val directory: File, source: UpdateSource, private val program: File? = findProgram()) : Updater {
    private val download = UpdateDownload(File(directory, "download"), source)
    override val canInstall get() = program != null

    /** Beside the program and so on the same disk, so that the parts only need another name. */
    private val stage = program?.let { File(it.parentFile, ".magcrop-update") }

    private fun name(version: String) = "MagCrop-$version-windows-x64.zip"

    override suspend fun findNewest() = download.findNewest()

    override suspend fun download(version: String, onStep: (InstallStep) -> Unit) {
        download.fetch(version, name(version), onStep)
    }

    override fun hasDownload(version: String) = canInstall && download.file(name(version)).isFile

    override fun cleanUp() {
        stage?.deleteRecursively()
        directory.deleteRecursively()
    }

    override suspend fun install(version: String): InstallStep = withContext(Dispatchers.IO) {
        val program = checkNotNull(program)
        val stage = checkNotNull(stage)
        try {
            stage.deleteRecursively()
            val zip = download.file(name(version))
            unpack(zip, stage)
            val parts = stage.listFiles()?.singleOrNull { it.isDirectory } ?: throw IOException("Not one folder in $zip")
            if (!File(parts, program.name).isFile) throw IOException("No program in $zip")
            startScript(program, parts, stage)
            InstallStep.Restarting
        } catch (e: IOException) {
            stage.deleteRecursively()
            throw InstallException(InstallFailure.REPLACE, e)
        }
    }

    override fun warn(message: String, cause: Throwable) = System.err.println("$message: $cause, ${cause.cause}")

    private fun unpack(zip: File, target: File) = ZipFile(zip).use { content ->
        for (entry in content.entries()) {
            val file = File(target, entry.name).normalize()
            if (!file.startsWith(target.normalize())) throw IOException("${entry.name} leads out of the folder")
            if (entry.isDirectory) {
                file.mkdirs()
            } else {
                file.parentFile.mkdirs()
                content.getInputStream(entry).use { input -> file.outputStream().use(input::copyTo) }
            }
        }
    }

    /** Paths travel as variables and never as text of the script, so any character in them is fine. */
    private fun startScript(program: File, parts: File, stage: File) {
        directory.mkdirs()
        val script = File(directory, "update.cmd").apply { writeText(SCRIPT.trimIndent().lines().joinToString("\r\n", postfix = "\r\n")) }
        // The folder can have any name, so it is not part of the command. Some computers want the dot.
        val builder = ProcessBuilder("cmd.exe", "/D", "/C", ".\\${script.name}").directory(directory)
        builder.environment().run {
            // Left behind by the starter of this program, it would confuse that of the next one.
            remove("_JPACKAGE_LAUNCHER")
            put("MC_NEW", parts.path)
            put("MC_OLD", File(stage, "old").path)
            put("MC_STAGE", stage.path)
            put("MC_FOLDER", program.parent)
            put("MC_PROGRAM", program.name)
            put("MC_PID", "${ProcessHandle.current().pid()}")
        }
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }

    companion object {
        /** Null when it runs from the source code, on another system, or from a folder that it cannot write to. */
        private fun findProgram(): File? {
            if (!System.getProperty("os.name").startsWith("Windows")) return null
            val program = System.getProperty("jpackage.app-path")?.let(::File)?.takeIf { it.isFile } ?: return null
            return try {
                File.createTempFile("magcrop", null, program.parentFile).delete()
                program
            } catch (_: IOException) {
                null
            }
        }

        /**
         * Programs of Windows go by their full path, since others may have the same name. Windows lets nobody move the folder
         * "runtime" as long as a part of the program runs, so that comes first.
         */
        private const val SCRIPT = """
            @echo off
            setlocal DisableDelayedExpansion
            set "MC_SYSTEM=%SystemRoot%\System32"
            for /l %%i in (1,1,600) do (
              "%MC_SYSTEM%\tasklist.exe" /fi "PID eq %MC_PID%" /nh 2> nul | "%MC_SYSTEM%\find.exe" " %MC_PID% " > nul || goto closed
              "%MC_SYSTEM%\ping.exe" 127.0.0.1 -n 2 > nul
            )
            exit
            :closed
            md "%MC_OLD%" > nul 2>&1
            for /l %%i in (1,1,30) do (
              move "%MC_FOLDER%\runtime" "%MC_OLD%\runtime" > nul 2>&1 && goto swap
              "%MC_SYSTEM%\ping.exe" 127.0.0.1 -n 2 > nul
            )
            goto start
            :swap
            move "%MC_FOLDER%\app" "%MC_OLD%\app" > nul 2>&1 || goto back
            move "%MC_FOLDER%\%MC_PROGRAM%" "%MC_OLD%\%MC_PROGRAM%" > nul 2>&1 || goto back
            move "%MC_NEW%\runtime" "%MC_FOLDER%\runtime" > nul 2>&1 || goto back
            move "%MC_NEW%\app" "%MC_FOLDER%\app" > nul 2>&1 || goto back
            move "%MC_NEW%\%MC_PROGRAM%" "%MC_FOLDER%\%MC_PROGRAM%" > nul 2>&1 || goto back
            rd /s /q "%MC_STAGE%" > nul 2>&1
            goto start
            :back
            for %%p in (runtime app) do if exist "%MC_OLD%\%%p" (
              rd /s /q "%MC_FOLDER%\%%p" > nul 2>&1
              move "%MC_OLD%\%%p" "%MC_FOLDER%\%%p" > nul 2>&1
            )
            if exist "%MC_OLD%\%MC_PROGRAM%" move /y "%MC_OLD%\%MC_PROGRAM%" "%MC_FOLDER%\%MC_PROGRAM%" > nul 2>&1
            :start
            start "" /d "%MC_FOLDER%" "%MC_FOLDER%\%MC_PROGRAM%"
        """
    }
}
