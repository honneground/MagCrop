package magcrop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import magcrop.core.SnapLevel
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** One block of a section. Its shape depends on its place among the others. */
private typealias Item = @Composable (ListItemShapes) -> Unit

/**
 * Everything that can be adjusted, and the version.
 *
 * [updates] is null where the app is always the newest version, and [onPickFolder] where results cannot be saved to a folder.
 */
@Composable
fun SettingsScreen(settings: AppSettings, updates: UpdateCheck?, onPickFolder: (() -> Unit)?, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val ground = MaterialTheme.colorScheme.surfaceContainer
    Column(modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection)) {
        LargeFlexibleTopAppBar(
            title = { Text(stringResource(Res.string.settings)) },
            navigationIcon = { BackButton(onClose) },
            // The scaffold already keeps clear of the system bars.
            windowInsets = WindowInsets(0),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = ground, scrolledContainerColor = ground),
            scrollBehavior = scroll,
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) {
            val wide = maxWidth >= 840.dp
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.TopCenter) {
                val gap = Arrangement.spacedBy(24.dp)
                if (wide) {
                    Row(Modifier.widthIn(max = 1200.dp).padding(16.dp, 8.dp, 16.dp, 24.dp), gap) {
                        Column(Modifier.weight(1f), gap) {
                            Appearance(settings)
                            About(updates)
                        }
                        Column(Modifier.weight(1f), gap) {
                            Cropping(settings, onPickFolder)
                            Loupe(settings)
                        }
                    }
                } else {
                    Column(Modifier.widthIn(max = MaxListWidth).padding(16.dp, 8.dp, 16.dp, 24.dp), gap) {
                        Appearance(settings)
                        Cropping(settings, onPickFolder)
                        Loupe(settings)
                        About(updates)
                    }
                }
            }
        }
    }
}

@Composable
private fun BackButton(onClose: () -> Unit) = IconButton(
    onClose,
    IconButtonDefaults.shapes(),
    Modifier.padding(horizontal = 4.dp),
    colors = IconButtonDefaults.iconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
) { Icon(painterResource(Res.drawable.ic_chevron), stringResource(Res.string.back)) }

@Composable
private fun Appearance(settings: AppSettings) = Section(
    Res.string.appearance,
    { shapes ->
        ChoiceItem(
            shapes, Res.drawable.ic_theme, Res.string.theme, null,
            listOf(ThemeMode.SYSTEM to Res.string.theme_system, ThemeMode.LIGHT to Res.string.theme_light, ThemeMode.DARK to Res.string.theme_dark),
            settings.theme,
        ) { settings.theme = it }
    },
    { shapes -> ColorItem(shapes, settings) },
)

@Composable
private fun Cropping(settings: AppSettings, onPickFolder: (() -> Unit)?) = Section(
    Res.string.cropping,
    { shapes ->
        ChoiceItem(
            shapes,
            if (settings.snap == SnapLevel.STRONG) Res.drawable.ic_magnet_strong else Res.drawable.ic_magnet,
            Res.string.snap,
            stringResource(
                when (settings.snap) {
                    SnapLevel.STRONG -> Res.string.snap_strong_hint
                    SnapLevel.SOFT -> Res.string.snap_soft_hint
                    SnapLevel.OFF -> Res.string.snap_off_hint
                },
            ),
            listOf(SnapLevel.STRONG to Res.string.snap_strong, SnapLevel.SOFT to Res.string.snap_soft, SnapLevel.OFF to Res.string.snap_off),
            settings.snap,
        ) { settings.snap = it }
    },
    { shapes ->
        ChoiceItem(
            shapes, Res.drawable.ic_lines, Res.string.lines,
            stringResource(
                when (settings.lineShare) {
                    LineShare.QUARTER -> Res.string.lines_quarter_hint
                    LineShare.HALF -> Res.string.lines_half_hint
                    LineShare.MOST -> Res.string.lines_most_hint
                },
            ),
            listOf(LineShare.QUARTER to Res.string.lines_quarter, LineShare.HALF to Res.string.lines_half, LineShare.MOST to Res.string.lines_most),
            settings.lineShare,
        ) { settings.lineShare = it }
    },
    { shapes ->
        InNewColors {
            SegmentedListItem(
                checked = settings.corners,
                onCheckedChange = { settings.corners = it },
                shapes = shapes,
                leadingContent = { ItemIcon(Res.drawable.ic_corners) },
                trailingContent = {
                    Switch(settings.corners, null, thumbContent = { Check(settings.corners, Modifier.size(SwitchDefaults.IconSize)) })
                },
                supportingContent = { Text(stringResource(Res.string.drag_corners_hint)) },
                colors = itemColors(),
            ) { ItemTitle(stringResource(Res.string.drag_corners)) }
        }
    },
    if (onPickFolder == null) null else { shapes ->
        ChoiceItem(
            shapes, Res.drawable.ic_folder, Res.string.folder, settings.folderName,
            listOf(false to Res.string.folder_default, true to Res.string.folder_other),
            settings.folder != null,
        ) { other -> if (other) onPickFolder() else settings.folder = null }
    },
)

@Composable
private fun Loupe(settings: AppSettings) = Section(
    Res.string.loupe,
    { shapes ->
        ChoiceItem(
            shapes, Res.drawable.ic_loupe, Res.string.loupe_view,
            stringResource(
                when (settings.loupe) {
                    LoupeMode.MIDDLE -> Res.string.loupe_middle_hint
                    LoupeMode.FINGER -> Res.string.loupe_finger_hint
                    LoupeMode.BOUNDARY -> Res.string.loupe_boundary_hint
                },
            ),
            listOf(LoupeMode.MIDDLE to Res.string.view_middle, LoupeMode.FINGER to Res.string.view_finger, LoupeMode.BOUNDARY to Res.string.view_boundary),
            settings.loupe,
        ) { settings.loupe = it }
    },
    { shapes ->
        ChoiceItem(
            shapes, Res.drawable.ic_size, Res.string.loupe_size, null,
            listOf(LoupeSize.SMALL to Res.string.size_small, LoupeSize.MEDIUM to Res.string.size_medium, LoupeSize.LARGE to Res.string.size_large),
            settings.loupeSize,
        ) { settings.loupeSize = it }
    },
)

@Composable
private fun About(updates: UpdateCheck?) {
    val browser = LocalUriHandler.current
    val status = updates?.status
    // Stays the same while the item disappears.
    val downloaded = remember { arrayOf("") }
    if (status is UpdateStatus.Available) downloaded[0] = status.release.version
    Section(
        Res.string.about,
        { shapes -> VersionItem(shapes, updates) },
        { shapes ->
            Unfold(status == UpdateStatus.Failed) {
                LinkItem(shapes, Res.drawable.ic_alert, stringResource(Res.string.update_check_failed), stringResource(Res.string.update_check_failed_hint)) {
                    browser.openUri("$PROJECT_PAGE/releases")
                }
            }
        },
        { shapes ->
            Unfold(updates != null && updates.isDownloaded && status is UpdateStatus.Available) {
                BlockItem(shapes) {
                    ItemRow(Res.drawable.ic_download, stringResource(Res.string.update_downloaded, downloaded[0]), stringResource(Res.string.update_downloaded_hint)) {
                        TextButton({ updates?.discard() }, ButtonDefaults.shapes()) { Text(stringResource(Res.string.discard)) }
                    }
                }
            }
        },
        { shapes ->
            LinkItem(shapes, Res.drawable.ic_code, stringResource(Res.string.github), PROJECT_PAGE.removePrefix("https://github.com/")) { browser.openUri(PROJECT_PAGE) }
        },
    )
}

/** A check mark that grows when it appears. */
@Composable
private fun Check(shown: Boolean, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        shown,
        enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
        exit = scaleOut(motion.fastEffectsSpec()) + fadeOut(motion.fastEffectsSpec()),
    ) { Icon(painterResource(Res.drawable.ic_check), null, modifier, tint) }
}

/** The version that runs now, and the next step towards a newer one. */
@Composable
private fun VersionItem(shapes: ListItemShapes, updates: UpdateCheck?) = BlockItem(shapes) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        CropHero(64.dp, busy = false)
        Column {
            Text(stringResource(Res.string.app_name), style = MaterialTheme.typography.headlineSmallEmphasized)
            Text(
                if (updates != null) stringResource(Res.string.version, updates.version) else stringResource(Res.string.web_version),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    if (updates != null) Swap(updates.status, key = { it is UpdateStatus.Available }) { status ->
        // All but the last share one button, which only changes its label.
        val (label, icon) = when (status) {
            UpdateStatus.NotChecked -> Res.string.check_updates to Res.drawable.ic_refresh
            UpdateStatus.Checking -> Res.string.checking_updates to null
            UpdateStatus.UpToDate -> Res.string.up_to_date to Res.drawable.ic_check
            UpdateStatus.Failed -> Res.string.try_again to Res.drawable.ic_refresh
            is UpdateStatus.Available -> Res.string.update_to to Res.drawable.ic_download
        }
        if (status is UpdateStatus.Available) PrimaryAction(stringResource(label, status.release.version), updates::show, icon = icon)
        else SecondaryAction(stringResource(label), updates::check, icon = icon, busy = status == UpdateStatus.Checking)
    }
}

/** Blocks that belong together, with a small gap between them and round corners around them. Those that are null are left out. */
@Composable
private fun Section(title: StringResource, vararg items: Item?) = Column {
    Text(
        stringResource(title),
        Modifier.padding(start = 16.dp, bottom = 12.dp),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleMediumEmphasized,
    )
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        val present = items.filterNotNull()
        present.forEachIndexed { index, item -> item(ListItemDefaults.segmentedShapes(index, present.size)) }
    }
}

@Composable
private fun itemColors() = MaterialTheme.colorScheme.run {
    ListItemDefaults.segmentedColors(
        containerColor = surfaceBright,
        selectedContainerColor = surfaceBright,
        selectedContentColor = onSurface,
        selectedSupportingContentColor = onSurfaceVariant,
    )
}

/** Starts [content] anew when the theme changes. List items would fade to the new colours by themselves, later than everything else. */
@Composable
private fun InNewColors(content: @Composable () -> Unit) = key(MaterialTheme.colorScheme.surfaceBright) { content() }

@Composable
private fun BlockItem(shapes: ListItemShapes, content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxWidth(), shapes.shape, MaterialTheme.colorScheme.surfaceBright) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp)) { content() }
    }

@Composable
private fun LinkItem(shapes: ListItemShapes, icon: DrawableResource, title: String, hint: String, onClick: () -> Unit) = InNewColors {
    SegmentedListItem(
        onClick = onClick,
        shapes = shapes,
        leadingContent = { ItemIcon(icon) },
        trailingContent = { Icon(painterResource(Res.drawable.ic_open), null) },
        supportingContent = { Text(hint) },
        colors = itemColors(),
    ) { ItemTitle(title) }
}

@Composable
private fun ItemRow(icon: DrawableResource, title: String, hint: String?, action: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        ItemIcon(icon)
        Column(Modifier.weight(1f)) {
            ItemTitle(title)
            if (hint != null) Swap(hint, alignment = Alignment.TopStart) { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
        }
        action()
    }

@Composable
private fun ItemTitle(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)

@Composable
private fun ItemIcon(icon: DrawableResource) = Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), Alignment.Center) {
    Icon(painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
}

/** Picks one of a few [choices] with connected buttons. */
@Composable
private fun <T> ChoiceItem(
    shapes: ListItemShapes,
    icon: DrawableResource,
    title: StringResource,
    hint: String?,
    choices: List<Pair<T, StringResource>>,
    current: T,
    onChoose: (T) -> Unit,
) = BlockItem(shapes) {
    ItemRow(icon, stringResource(title), hint)
    Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        choices.forEachIndexed { index, (value, name) ->
            ToggleButton(
                checked = value == current,
                onCheckedChange = { onChoose(value) },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = PaddingValues(8.dp),
            ) { Text(stringResource(name), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun ColorItem(shapes: ListItemShapes, settings: AppSettings) = BlockItem(shapes) {
    // As shown at the moment, which can be a little behind the setting.
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val hasSystem = systemColorScheme(dark) != null
    val current = if (settings.accent == Accent.SYSTEM && !hasSystem) Accent.VIOLET else settings.accent
    ItemRow(Res.drawable.ic_color, stringResource(Res.string.color), stringResource(current.title))
    Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp)) {
        for (accent in Accent.entries) if (accent != Accent.SYSTEM || hasSystem) {
            Box(Modifier.weight(1f, fill = false)) { Swatch(accent, dark, accent == current) { settings.accent = accent } }
        }
    }
}

private val Accent.title
    get() = when (this) {
        Accent.SYSTEM -> Res.string.color_system
        Accent.VIOLET -> Res.string.color_violet
        Accent.BLUE -> Res.string.color_blue
        Accent.GREEN -> Res.string.color_green
        Accent.ORANGE -> Res.string.color_orange
        Accent.ROSE -> Res.string.color_rose
    }

/** A circle in the main colour of [accent] that turns into a cookie when it is chosen. */
@Composable
private fun Swatch(accent: Accent, dark: Boolean, chosen: Boolean, onChoose: () -> Unit) {
    val colors = colorsOf(accent, dark)
    val name = stringResource(accent.title)
    val morph = remember { Morph(MaterialShapes.Circle, MaterialShapes.Cookie9Sided) }
    val progress by animateFloatAsState(if (chosen) 1f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec())
    val shape = remember(progress) { MorphShape(morph, progress.coerceIn(0f, 1f)) }
    Box(
        Modifier
            .widthIn(max = 56.dp)
            .aspectRatio(1f)
            .clip(shape)
            .background(colors.primary)
            .selectable(chosen, role = Role.RadioButton, onClick = onChoose)
            .semantics { contentDescription = name },
        Alignment.Center,
    ) { Check(chosen, tint = colors.onPrimary) }
}

private class MorphShape(private val morph: Morph, private val progress: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        // The shapes of Material are one unit wide and high.
        val path = morph.toPath(progress)
        path.transform(Matrix().apply { scale(size.width, size.height) })
        return Outline.Generic(path)
    }
}
