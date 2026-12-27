package magcrop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import magcrop.core.isNewer

const val PROJECT_PAGE = "https://github.com/honneground/MagCrop"

/** A published version. [notes] is plain text, [date] looks like 2026-12-27, and both can be empty. */
class Release(val version: String, val notes: String = "", val date: String = "") {
    val page get() = "$PROJECT_PAGE/releases/tag/v$version"
}

sealed interface UpdateStatus {
    data object NotChecked : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data object Failed : UpdateStatus
    class Available(val release: Release) : UpdateStatus
}

/** How far the installation of a new version has come. */
sealed interface InstallStep {
    data object NotStarted : InstallStep

    /** [total] is 0 until it is known. */
    data class Downloading(val done: Long, val total: Long) : InstallStep
    data object Verifying : InstallStep

    /** Android wants the user to allow this app to install others, once. */
    data object NeedsPermission : InstallStep

    /** Android asks the user, and does the rest. */
    data object Confirming : InstallStep

    /** Everything is prepared. The app has to close now, and comes back as the new version. */
    data object Restarting : InstallStep
    data class Failed(val reason: InstallFailure) : InstallStep
}

enum class InstallFailure { DOWNLOAD, UNTRUSTED, REPLACE }

class InstallException(val reason: InstallFailure, cause: Throwable? = null) : Exception(reason.name, cause)

/** Finds, fetches and installs new versions. The suspending functions choose their own threads. */
interface Updater {
    /** The version that runs now. */
    val version: String

    /** False where this copy cannot replace itself, so that only the download page is left. */
    val canInstall: Boolean

    suspend fun findNewest(): Release

    /** Leaves the package on this device, whole and with a valid signature, or throws an [InstallException]. Continues interrupted downloads. */
    suspend fun download(version: String, onStep: (InstallStep) -> Unit)

    /** Whether the package is there already. */
    fun hasDownload(version: String): Boolean

    /** Installs what [download] has left, as far as that goes without the user. */
    suspend fun install(version: String): InstallStep

    /** Leads to the place where the user can give the permission. */
    fun askForPermission() = Unit

    /** Removes everything that updates have left. */
    fun cleanUp()

    fun warn(message: String, cause: Throwable)
}

/**
 * Looks for a newer version, and downloads and installs it. Goes online only when the user asks for it.
 *
 * [memory] keeps a version whose installation was not finished. [isIdle] tells whether the app may be closed.
 */
class UpdateCheck(private val updater: Updater, private val memory: TextFile, private val scope: CoroutineScope, private val isIdle: () -> Boolean) {
    var status by mutableStateOf<UpdateStatus>(UpdateStatus.NotChecked)
        private set
    var step by mutableStateOf<InstallStep>(InstallStep.NotStarted)
        private set

    /** Whether the user is reading about the new version. */
    var isShown by mutableStateOf(false)
        private set

    /** Whether the new version waits on this device. */
    var isDownloaded by mutableStateOf(false)
        private set
    val version get() = updater.version
    val canInstall get() = updater.canInstall
    private var installation: Job? = null

    init {
        scope.launch { resume() }
    }

    /** Offers a version again that was downloaded and never installed, and clears away what an update has left. */
    private suspend fun resume() {
        try {
            val lines = inBackground { memory.read() }?.lines()?.takeIf { it.size >= 3 } ?: return
            val release = Release(lines[0], lines.drop(3).joinToString("\n"), lines[2])
            if (!isNewer(release.version, version)) return forget()
            if (status != UpdateStatus.NotChecked || !inBackground { updater.hasDownload(release.version) }) return
            status = UpdateStatus.Available(release)
            isDownloaded = true
            // Android may have ended the app while the user gave the permission.
            if (lines[1] == WAITING) {
                isShown = true
                install()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updater.warn("Could not continue the update", e)
        }
    }

    fun check() {
        if (status == UpdateStatus.Checking || installation?.isActive == true) return
        status = UpdateStatus.Checking
        scope.launch {
            status = try {
                val release = updater.findNewest()
                if (isNewer(release.version, version)) {
                    isDownloaded = inBackground { updater.hasDownload(release.version) }
                    isShown = true
                    UpdateStatus.Available(release)
                } else {
                    UpdateStatus.UpToDate
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updater.warn("Could not check for updates", e)
                UpdateStatus.Failed
            }
        }
    }

    /** Downloads the new version and puts it in the place of this one, or goes on with that. */
    fun install() {
        val release = (status as? UpdateStatus.Available)?.release ?: return
        val before = installation
        if (before?.isActive == true) return
        step = InstallStep.Downloading(0, 0)
        installation = scope.launch {
            val self = currentCoroutineContext().job
            fun show(next: InstallStep) {
                // The download reports from another thread.
                scope.launch { if (self.isActive) step = next }
            }
            // A cancelled one may still wait for the network, and both write to the same file.
            before?.join()
            step = try {
                remember(release)
                updater.download(release.version, ::show)
                isDownloaded = true
                step = InstallStep.Verifying
                if (!isIdle()) InstallStep.NotStarted
                else updater.install(release.version).also { if (it == InstallStep.NeedsPermission) remember(release, WAITING) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updater.warn("Could not install the update", e)
                InstallStep.Failed((e as? InstallException)?.reason ?: InstallFailure.DOWNLOAD)
            }
        }
    }

    /** What has arrived so far stays for the next time. */
    fun cancel() {
        if (step !is InstallStep.Downloading) return
        installation?.cancel()
        step = InstallStep.NotStarted
    }

    fun askForPermission() = updater.askForPermission()

    /** The user comes back to the app, maybe from giving the permission. */
    fun onReturn() {
        if (step == InstallStep.NeedsPermission) install()
    }

    fun show() {
        isShown = status is UpdateStatus.Available
    }

    /** An installation under way stays in sight, since the app closes at its end. */
    fun dismiss() {
        if (installation?.isActive == true || step == InstallStep.Restarting) return
        val release = (status as? UpdateStatus.Available)?.release
        if (step == InstallStep.NeedsPermission && release != null) scope.launch { remember(release) }
        step = InstallStep.NotStarted
        isShown = false
    }

    /** Deletes a downloaded version without installing it. */
    fun discard() {
        if (installation?.isActive == true) return
        isDownloaded = false
        status = UpdateStatus.NotChecked
        scope.launch { forget() }
    }

    private suspend fun remember(release: Release, state: String = "") = access {
        memory.write(listOf(release.version, state, release.date, release.notes).joinToString("\n"))
    }

    private suspend fun forget() = access {
        memory.write("")
        updater.cleanUp()
    }

    /** Without its memory, an update only has to start over. */
    private suspend fun access(block: () -> Unit) = try {
        inBackground { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        updater.warn("Could not store the state of the update", e)
    }

    private companion object {
        const val WAITING = "waiting"
    }
}
