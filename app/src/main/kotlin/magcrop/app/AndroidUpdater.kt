package magcrop.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import magcrop.ui.InstallException
import magcrop.ui.InstallFailure
import magcrop.ui.InstallStep
import magcrop.ui.UpdateDownload
import magcrop.ui.UpdateSource
import magcrop.ui.Updater

/** Hands the package to Android, which asks the user and only takes one with the signature of this app. */
class AndroidUpdater(private val app: Context) : Updater {
    private val download = UpdateDownload(File(app.cacheDir, "updates"), source())
    override val version get() = BuildConfig.VERSION_NAME
    override val canInstall get() = true

    private fun name(version: String) = "MagCrop-$version.apk"

    override suspend fun findNewest() = download.findNewest()

    override suspend fun download(version: String, onStep: (InstallStep) -> Unit) {
        download.fetch(version, name(version), onStep)
    }

    override fun hasDownload(version: String) = download.file(name(version)).isFile

    override suspend fun install(version: String): InstallStep {
        if (!app.packageManager.canRequestPackageInstalls()) return InstallStep.NeedsPermission
        val address = FileProvider.getUriForFile(app, "${app.packageName}.updates", download.file(name(version)))
        open(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(address, "application/vnd.android.package-archive")
                // A window left over from the last update would come back instead of the new one.
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        return InstallStep.Confirming
    }

    override fun askForPermission() = try {
        open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")))
    } catch (e: InstallException) {
        warn("No settings for installing apps", e)
    }

    private fun open(intent: Intent) = try {
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        throw InstallException(InstallFailure.REPLACE, e)
    }

    override fun cleanUp() = download.clear()

    override fun warn(message: String, cause: Throwable) {
        Log.w("MagCrop", message, cause)
    }

    /** A debug build can be pointed to another place from outside. A released one cannot. */
    private fun source(): UpdateSource {
        val file = File(app.filesDir, "update-source.txt")
        return if (BuildConfig.DEBUG && file.isFile) UpdateSource.read(file) else UpdateSource()
    }
}
