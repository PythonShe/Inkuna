package app.inkuna.android.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.BrightnessLow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.inkuna.android.R
import app.inkuna.android.model.AppSettings
import app.inkuna.android.ui.components.BookCover
import app.inkuna.android.ui.components.InkButton
import app.inkuna.android.ui.components.InkButtonVariant
import app.inkuna.core.Chapter as CoreChapter
import app.inkuna.core.ChapterPositionRange
import app.inkuna.core.Publication as CorePublication
import kotlin.math.abs
import app.inkuna.android.ui.components.inkShadow
import app.inkuna.android.ui.components.hairlineThickness
import app.inkuna.android.ui.theme.InkMotion
import app.inkuna.android.ui.theme.InkRadius
import app.inkuna.android.ui.theme.InkSerif
import app.inkuna.android.ui.theme.InkSpace
import app.inkuna.android.ui.theme.InkTheme
import app.inkuna.android.ui.theme.InkType
import app.inkuna.android.ui.theme.ReadingTheme
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape

private val sheetShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)

/**
 * Small recessed circular close control shared by the reader overlays. The
 * disc stays 32dp; the hit area grows to the 48dp Android floor around it.
 */
@Composable
fun SheetCloseButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ink = InkTheme.colors
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(32.dp)
            .clip(InkRadius.pillShape)
            .background(ink.bgRecessed)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Outlined.Close,
            contentDescription = stringResource(R.string.a11y_close),
            tint = ink.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * Explicit dismissals must run the sheet's own hide animation first —
 * dropping the composable straight out snaps the sheet and scrim away in a
 * single frame while a drag-dismiss of the same sheet glides.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberSheetDismiss(
    sheetState: SheetState,
    onDismiss: () -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            if (!sheetState.isVisible) onDismiss()
        }
    }
}

/** The two pages the Theme & type sheet swaps between. */
private enum class ThemeSheetPage { ThemeType, Customize }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeTypeSheet(
    snapshot: AppSettings.Snapshot,
    settings: AppSettings,
    liveFamily: FontFamily?,
    publisherFamily: FontFamily?,
    onBrightnessPreview: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val ink = InkTheme.colors
    val haptics = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState()
    val dismiss = rememberSheetDismiss(sheetState, onDismiss)

    // One modal sheet, two pages: stacking a second ModalBottomSheet would
    // paint a second scrim and elevation, which M3 forbids. The Customize
    // page is tall, so entering it expands the sheet.
    var page by rememberSaveable { mutableStateOf(ThemeSheetPage.ThemeType) }
    LaunchedEffect(page) {
        if (page == ThemeSheetPage.Customize) sheetState.expand()
    }
    // Predictive back pops to level 1 before the sheet dismisses.
    BackHandler(enabled = page == ThemeSheetPage.Customize) {
        page = ThemeSheetPage.ThemeType
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ink.bgSurface,
        scrimColor = ink.scrim,
        shape = sheetShape,
    ) {
        val themeTypeTitle = stringResource(R.string.reader_menu_theme_type)
        val customizeTitle = stringResource(R.string.reader_customize)
        val customizeA11y = stringResource(R.string.a11y_customize_appearance)
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                val forward = targetState == ThemeSheetPage.Customize
                val enter = slideInHorizontally(
                    tween(InkMotion.durFast, easing = InkMotion.easeQuiet)
                ) { full -> if (forward) full / 3 else -full / 3 } +
                    fadeIn(tween(InkMotion.durFast, easing = InkMotion.easeQuiet))
                val exit = slideOutHorizontally(
                    tween(InkMotion.durFast, easing = InkMotion.easeQuiet)
                ) { full -> if (forward) -full / 3 else full / 3 } +
                    fadeOut(tween(InkMotion.durFast, easing = InkMotion.easeQuiet))
                (enter togetherWith exit).using(SizeTransform(clip = false))
            },
            label = "themeSheetPage",
        ) { current ->
            when (current) {
                ThemeSheetPage.ThemeType -> Column(
                    Modifier
                        .padding(
                            start = InkSpace.pageMargin,
                            end = InkSpace.pageMargin,
                            bottom = InkSpace.s6,
                        )
                        .semantics { paneTitle = themeTypeTitle },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            themeTypeTitle,
                            style = InkType.heading,
                            color = ink.textDisplay,
                            modifier = Modifier.weight(1f),
                        )
                        SheetCloseButton(onClick = dismiss)
                    }
                    Spacer(Modifier.height(InkSpace.s4))
                    TextSizeStepper(
                        step = snapshot.textSizeStep,
                        onStep = { newStep ->
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            settings.setTextSizeStep(newStep)
                        },
                    )
                    Spacer(Modifier.height(14.dp))
                    BrightnessRow(
                        brightness = snapshot.brightness,
                        onPreview = onBrightnessPreview,
                        onCommit = { value -> settings.setBrightness(value) },
                    )
                    Spacer(Modifier.height(InkSpace.s4))
                    ThemeGrid(
                        selected = snapshot.readingTheme,
                        onPick = { theme ->
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            settings.setReadingTheme(theme)
                        },
                    )
                    Spacer(Modifier.height(14.dp))
                    InkButton(
                        text = customizeTitle,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            page = ThemeSheetPage.Customize
                        },
                        variant = InkButtonVariant.Recessed,
                        icon = Icons.Outlined.Tune,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = customizeA11y },
                    )
                }

                ThemeSheetPage.Customize -> Box(
                    Modifier.semantics { paneTitle = customizeTitle },
                ) {
                        CustomizePanel(
                            snapshot = snapshot,
                            settings = settings,
                            liveFamily = liveFamily,
                            publisherFamily = publisherFamily,
                            onBack = { page = ThemeSheetPage.ThemeType },
                        onClose = dismiss,
                    )
                }
            }
        }
    }
}

/** Split A− / A+ stepper over the seven-step reading scale. */
@Composable
private fun TextSizeStepper(step: Int, onStep: (Int) -> Unit) {
    val ink = InkTheme.colors
    val canShrink = step > 0
    val canGrow = step < AppSettings.TEXT_SIZE_STEPS.lastIndex
    // heightIn, not height: the A/A specimens are sp-sized, so a hard 40dp
    // beheads them on the one sheet an accessibility reader opens first.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(InkRadius.pillShape)
            .background(ink.bgRecessed),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepperHalf(
            fontSize = 13.5f,
            enabled = canShrink,
            label = stringResource(R.string.a11y_smaller_text),
            onClick = { if (canShrink) onStep(step - 1) },
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier
                .padding(vertical = 12.dp)
                .width(hairlineThickness())
                .height(24.dp)
                .background(ink.borderHairline)
        )
        StepperHalf(
            fontSize = 19f,
            enabled = canGrow,
            label = stringResource(R.string.a11y_larger_text),
            onClick = { if (canGrow) onStep(step + 1) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StepperHalf(
    fontSize: Float,
    enabled: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink = InkTheme.colors
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "A",
            fontFamily = InkSerif,
            fontWeight = FontWeight.Medium,
            fontSize = fontSize.sp,
            color = if (enabled) ink.textDisplay else ink.textTertiary,
        )
    }
}

@Composable
private fun BrightnessRow(
    brightness: Float,
    onPreview: (Float) -> Unit,
    onCommit: (Float) -> Unit,
) {
    val ink = InkTheme.colors
    // The veil still follows the thumb — through an in-memory preview — but
    // only the released value reaches DataStore, which was otherwise taking
    // a whole-file read-modify-write per pointer sample.
    var value by remember { mutableFloatStateOf(brightness) }
    val a11yLabel = stringResource(R.string.a11y_page_brightness)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(InkSpace.s3),
    ) {
        Icon(
            Icons.Outlined.BrightnessLow,
            contentDescription = null,
            tint = ink.textTertiary,
            modifier = Modifier.size(18.dp),
        )
        // The native M3 slider, only recolored to the ink palette — the
        // platform's own handle, thumb-track gap, and touch feedback,
        // matching the plain tinted UISlider on iOS.
        Slider(
            value = value,
            onValueChange = {
                value = it
                onPreview(it)
            },
            onValueChangeFinished = { onCommit(value) },
            colors = SliderDefaults.colors(
                thumbColor = ink.accent,
                activeTrackColor = ink.accent,
                inactiveTrackColor = ink.bgRecessed,
            ),
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = a11yLabel },
        )
        Icon(
            Icons.Outlined.BrightnessHigh,
            contentDescription = null,
            tint = ink.textTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun ThemeGrid(selected: ReadingTheme, onPick: (ReadingTheme) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ReadingTheme.entries.chunked(2).forEach { rowThemes ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowThemes.forEach { theme ->
                    ThemeTile(
                        theme = theme,
                        chosen = theme == selected,
                        onPick = onPick,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeTile(
    theme: ReadingTheme,
    chosen: Boolean,
    onPick: (ReadingTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink = InkTheme.colors
    val name = stringResource(theme.nameRes)
    val tileLabel = stringResource(R.string.a11y_theme_tile, name, stringResource(theme.subtitleRes))
    Row(
        modifier = modifier
            .inkShadow(2.dp, InkRadius.mdShape)
            .clip(InkRadius.mdShape)
            .background(theme.background)
            .border(2.dp, if (chosen) ink.accent else Color.Transparent, InkRadius.mdShape)
            .clickable(role = Role.Button) { onPick(theme) }
            .semantics {
                contentDescription = tileLabel
                selected = chosen
            }
            .padding(horizontal = InkSpace.s4, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            "Aa",
            fontFamily = InkSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 21.5.sp,
            color = theme.foreground,
        )
        Text(
            name,
            style = InkType.caption,
            color = theme.foreground.copy(alpha = 0.75f),
        )
    }
}

/**
 * The core's flattened TOC. Rows are numbered by TOC order and indented by
 * depth; the trailing "p. N" is the chapter resource's first synthetic
 * position — honest numbers, never invented pages — and is simply absent
 * until positions are known.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentsSheet(
    publication: CorePublication,
    chapters: List<CoreChapter>,
    positionRanges: List<ChapterPositionRange>,
    currentPosition: UInt?,
    pageInfo: String,
    onSelect: (CoreChapter) -> Unit,
    onDismiss: () -> Unit,
) {
    val ink = InkTheme.colors
    val sheetState = rememberModalBottomSheetState()
    val dismiss = rememberSheetDismiss(sheetState, onDismiss)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ink.bgSurface,
        scrimColor = ink.scrim,
        shape = sheetShape,
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(13.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = InkSpace.s4, end = InkSpace.s4, bottom = InkSpace.s3),
            ) {
                BookCover(
                    title = publication.title,
                    author = publication.authors.joinToString(", "),
                    width = 34.dp,
                    seed = abs(publication.id.hashCode()),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        publication.title,
                        style = InkType.heading.copy(fontSize = 15.sp, lineHeight = 19.sp),
                        color = ink.textDisplay,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        pageInfo,
                        style = InkType.caption,
                        color = ink.textTertiary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                SheetCloseButton(onClick = dismiss)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(hairlineThickness())
                    .background(ink.borderHairline)
            )
            LazyColumn(
                modifier = Modifier.padding(horizontal = InkSpace.s4),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    top = 6.dp,
                    bottom = 14.dp,
                ),
            ) {
                itemsIndexed(
                    chapters,
                    key = { _, chapter -> chapter.id },
                ) { _, chapter ->
                    val range = positionRanges.firstOrNull { it.chapterIdx == chapter.idx }
                    val position = range?.startPosition
                    val current = currentPosition
                        ?.let { ReaderPositions.chapterRange(positionRanges, it)?.chapterIdx == chapter.idx }
                        ?: false
                    val numeral = (chapter.idx + 1u).toString()
                    val rowLabel = if (position != null) {
                        stringResource(
                            R.string.a11y_chapter_row, numeral, chapter.title, position.toInt(),
                        )
                    } else {
                        stringResource(R.string.a11y_chapter_row_no_page, numeral, chapter.title)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(InkSpace.s3),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(InkRadius.smShape)
                            .background(if (current) ink.accentSoft else Color.Transparent)
                            .clickable {
                                onSelect(chapter)
                                dismiss()
                            }
                            .clearAndSetSemantics {
                                contentDescription = rowLabel
                                role = Role.Button
                                selected = current
                            }
                            .padding(horizontal = 10.dp, vertical = 13.dp),
                    ) {
                        Text(
                            numeral,
                            style = InkType.caption,
                            color = if (current) ink.accentText else ink.textTertiary,
                            modifier = Modifier
                                .padding(start = (chapter.depth.toInt() * 12).dp)
                                .widthIn(min = 22.dp),
                        )
                        Text(
                            chapter.title,
                            style = InkType.reading.copy(
                                fontSize = 16.sp,
                                lineHeight = 21.sp,
                                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (current) ink.accentText else ink.textDisplay,
                            modifier = Modifier.weight(1f),
                        )
                        if (position != null) {
                            Text(
                                stringResource(R.string.reader_chapter_page, position.toInt()),
                                style = InkType.caption,
                                color = ink.textTertiary,
                            )
                        }
                    }
                }
            }
        }
    }
}
