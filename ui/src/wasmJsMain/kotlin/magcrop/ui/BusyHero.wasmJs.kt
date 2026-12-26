package magcrop.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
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
internal actual fun BusyHero(size: Dp, container: Color, content: Color) = HtmlElementView(
    factory = { (document.createElement("div") as HTMLElement).apply { innerHTML = heroMarkup(container.css(), content.css()) } },
    modifier = Modifier.size(size),
)

private fun Color.css() = "#" + (toArgb() and 0xFFFFFF).toString(16).padStart(6, '0')

private fun heroMarkup(container: String, content: String): String {
    val bounds = HeroPolygon.calculateBounds()
    val shape = HeroPolygon.cubics.joinToString(" ", "M${HeroPolygon.cubics[0].anchor0X},${HeroPolygon.cubics[0].anchor0Y} ", "Z") {
        "C${it.control0X},${it.control0Y} ${it.control1X},${it.control1Y} ${it.anchor1X},${it.anchor1Y}"
    }
    val left = (bounds[0] + bounds[2] - 1) / 2
    val top = (bounds[1] + bounds[3] - 1) / 2
    val margin = (1 - HERO_ICON_SHARE) * 50
    fun beat(name: String, transform: (BeatFrame) -> String) =
        "@keyframes $name { ${BeatFrames.joinToString(" ") { "${it.millis * 100f / BEAT_MILLIS}% { transform: ${transform(it)}; }" }} }"
    fun play(name: String) = "position: absolute; will-change: transform; animation: $name ${BEAT_MILLIS}ms cubic-bezier(${BeatEasing.joinToString()}) infinite;"
    fun corner(name: String, path: String) =
        """<svg viewBox="0 0 $ICON_GRID $ICON_GRID" style="${play(name)} inset: $margin%; overflow: visible;"><path d="$path" fill="none" stroke="$content" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>"""
    return """
        <style>
            ${beat("magcrop-turn") { "rotate(${it.degrees}deg)" }}
            ${beat("magcrop-lower-left") { "translate(${-it.gap * 100 / ICON_GRID}%, ${it.gap * 100 / ICON_GRID}%)" }}
            ${beat("magcrop-upper-right") { "translate(${it.gap * 100 / ICON_GRID}%, ${-it.gap * 100 / ICON_GRID}%)" }}
        </style>
        <div style="position: relative; width: 100%; height: 100%;">
            <svg viewBox="$left $top 1 1" style="${play("magcrop-turn")} inset: 0; transform-origin: ${HeroPivot.x * 100}% ${HeroPivot.y * 100}%;"><path d="$shape" fill="$container"/></svg>
            ${corner("magcrop-lower-left", LOWER_LEFT_CORNER)}
            ${corner("magcrop-upper-right", UPPER_RIGHT_CORNER)}
        </div>
    """
}
