package magcrop.web

import kotlin.js.JsArray
import magcrop.ui.TextFile
import org.khronos.webgl.Int8Array

/** A file the user picked, dropped or pasted. See `browser.js` for the other side of these functions. */
external interface BrowserFile : JsAny {
    val name: String
    val data: Int8Array
}

/** Whenever the user adds images in any way, calls [start] with their number and then [action] once they have been read. */
fun onFiles(start: (Int) -> Unit, action: (JsArray<BrowserFile>) -> Unit): Unit = js("magcrop.onFiles(start, action)")

fun pickFiles(): Unit = js("magcrop.pick()")

/** Collects files for the next [saveFiles]. */
fun addFile(name: String, data: Int8Array): Unit = js("magcrop.add(name, data)")

/** Downloads the collected files, as a ZIP archive if there are several. */
fun saveFiles(): Unit = js("magcrop.save()")

/** Calls [action] for the back button of the browser. It returns false if there is nothing to go back to. */
fun onBack(action: () -> Boolean): Unit = js("magcrop.onBack(action)")

fun hideSplash(): Unit = js("magcrop.ready()")

/** Lets the page around the app and the title bar of an installed app follow the theme. */
fun showTheme(dark: Boolean): Unit = js("magcrop.showTheme(dark)")

fun logWarning(message: String): Unit = js("console.warn(message)")

private fun readItem(key: String): String? = js("localStorage.getItem(key)")

private fun writeItem(key: String, text: String): Unit = js("localStorage.setItem(key, text)")

/** A short text that the browser keeps. */
class StoredText(private val key: String) : TextFile {
    override fun read(): String? = readItem(key)
    override fun write(text: String) = writeItem(key, text)
}
