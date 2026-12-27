package magcrop.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.HtmlElementView
import kotlinx.browser.document
import org.w3c.dom.HTMLElement

/**
 * Browsers decode images on the thread that also draws the app. Only style sheet animations of whole elements go on meanwhile,
 * so every moving part is an element of its own.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun BusyHero(size: Dp) = HtmlElementView(
    factory = { (document.createElement("div") as HTMLElement).apply { innerHTML = heroMarkup() } },
    modifier = Modifier.size(size),
)

private fun Long.css() = "#" + (this and 0xFFFFFF).toString(16).padStart(6, '0')

private fun heroMarkup(): String {
    fun beat(name: String, transform: (BeatFrame) -> String) =
        "@keyframes $name { ${BeatFrames.joinToString(" ") { "${it.millis * 100f / BEAT_MILLIS}% { transform: ${transform(it)}; }" }} }"
    fun play(name: String) = "position: absolute; inset: 0; will-change: transform; animation: $name ${BEAT_MILLIS}ms cubic-bezier(${BeatEasing.joinToString()}) infinite;"
    fun part(name: String, content: String) = """<svg viewBox="0 0 ${AppIcon.GRID} ${AppIcon.GRID}" style="${play(name)}">$content</svg>"""
    fun shift(distance: Float) = (distance * 100 / AppIcon.GRID).let { "translate($it%, ${-it}%)" }
    return with(AppIcon) {
        """
        <style>
            ${beat("magcrop-pulse") { "scale(${it.scale})" }}
            ${beat("magcrop-magnet") { shift(-it.gap) }}
            ${beat("magcrop-corner") { shift(it.gap) }}
        </style>
        <div style="position: relative; width: 100%; height: 100%;">
            <div style="${play("magcrop-pulse")}">
                <svg viewBox="0 0 $GRID $GRID" style="position: absolute; inset: 0;"><path d="$TILE" fill="${TILE_COLOR.css()}"/></svg>
                ${part("magcrop-magnet", """<g transform="translate($MAGNET_X $MAGNET_Y) rotate($MAGNET_DEGREES) scale($MAGNET_SCALE)"><path d="$MAGNET" fill="${MAGNET_COLOR.css()}"/><path d="$TIPS" fill="${TIPS_COLOR.css()}"/></g>""")}
                ${part("magcrop-corner", """<path d="$CORNER" fill="none" stroke="${CORNER_COLOR.css()}" stroke-width="$CORNER_WIDTH" stroke-linecap="round" stroke-linejoin="round"/>""")}
            </div>
        </div>
        """
    }
}
