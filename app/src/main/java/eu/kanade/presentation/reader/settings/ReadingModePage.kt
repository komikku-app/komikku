package eu.kanade.presentation.reader.settings

import android.content.res.Configuration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import eu.kanade.domain.manga.model.readerOrientation
import eu.kanade.domain.manga.model.readingMode
import eu.kanade.presentation.reader.components.SpringLoadedSliderPreview
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonViewer
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.SettingsChipRow
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.SliderItem
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import java.text.NumberFormat

// KMK -->
private val SliderPresetStrings = listOf(
    KMR.strings.pref_spring_loaded_slider_preset_1,
    KMR.strings.pref_spring_loaded_slider_preset_2,
    KMR.strings.pref_spring_loaded_slider_preset_3,
)

private fun Modifier.blockPointerInput(blocked: Boolean): Modifier = if (blocked) {
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                    .changes
                    .forEach { it.consume() }
            }
        }
    }
} else {
    this
}

private data class SliderCustomKey(
    val isLandscape: Boolean,
    val position: ReaderPreferences.SpringLoadedSliderPosition,
    val param: ActiveSliderSetting,
    val presetIndex: Int,
)
// KMK <--

@Composable
internal fun ReadingModePage(
    screenModel: ReaderSettingsScreenModel,
    // KMK -->
    onPreviewChanged: (SpringLoadedSliderPreview) -> Unit = {},
    initialSliderPosition: ReaderPreferences.SpringLoadedSliderPosition? = null,
    onInitialSliderPositionConsumed: () -> Unit = {},
    onStartDragPosition: (ReaderPreferences.SpringLoadedSliderPosition) -> Unit = {},
    // KMK <--
) {
    // KMK -->
    val manga by screenModel.mangaFlow.collectAsState()
    val readingMode = remember(manga) { ReadingMode.fromPreference(manga?.readingMode?.toInt()) }
    val viewer by screenModel.viewerFlow.collectAsState()
    val isWebtoonMode = viewer is WebtoonViewer || readingMode.type is ReadingMode.ViewerType.Webtoon

    var editingSliderPosition by remember {
        mutableStateOf(initialSliderPosition?.effectiveFor(isWebtoonMode))
    }
    LaunchedEffect(initialSliderPosition, isWebtoonMode) {
        if (initialSliderPosition != null) {
            editingSliderPosition = initialSliderPosition.effectiveFor(isWebtoonMode)
            onInitialSliderPositionConsumed()
        }
    }

    val currentEditingPosition = editingSliderPosition?.effectiveFor(isWebtoonMode)
    if (currentEditingPosition != null) {
        SpringLoadedSliderSettingsPage(
            screenModel = screenModel,
            position = currentEditingPosition,
            onBack = { editingSliderPosition = null },
            onPreviewChanged = onPreviewChanged,
            onStartDragPosition = { onStartDragPosition(currentEditingPosition) },
        )
        return
    }

    val springLoadedSlider by screenModel.preferences.springLoadedSlider.collectAsState()
    val springLoadedSliderPosition by screenModel.preferences.springLoadedSliderPosition.collectAsState()
    val effectiveSliderPosition = springLoadedSliderPosition.effectiveFor(isWebtoonMode)
    val springLoadedSliderInvertMode by screenModel.preferences.springLoadedSliderInvertMode.collectAsState()
    val springLoadedSliderSize by screenModel.preferences.springLoadedSliderSize.collectAsState()
    val springLoadedSliderOpacity by screenModel.preferences.springLoadedSliderOpacity.collectAsState()
    val activePresetPref = remember(effectiveSliderPosition) {
        screenModel.preferences.springLoadedSliderActivePreset(effectiveSliderPosition)
    }
    val activePresetIndex by activePresetPref.collectAsState()

    val opacityInteraction = remember { MutableInteractionSource() }
    val isOpacityActive by opacityInteraction.collectIsDraggedAsState()
    val isOpacityPressed by opacityInteraction.collectIsPressedAsState()
    val isOpacityInteracting = isOpacityActive || isOpacityPressed
    val pageOtherAlpha by animateFloatAsState(
        targetValue = if (isOpacityInteracting) 0f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "readingModePageOtherAlpha",
    )
    LaunchedEffect(isOpacityInteracting, effectiveSliderPosition) {
        if (isOpacityInteracting) {
            onPreviewChanged(SpringLoadedSliderPreview.Normal(effectiveSliderPosition))
        } else {
            onPreviewChanged(SpringLoadedSliderPreview.None)
        }
    }
    val isPageOtherInteractive = !isOpacityInteracting && pageOtherAlpha > 0.05f

    Column(
        modifier = Modifier
            .graphicsLayer { alpha = pageOtherAlpha }
            .blockPointerInput(!isPageOtherInteractive),
    ) {
        // KMK <--
        HeadingItem(MR.strings.pref_category_for_this_series)

        SettingsChipRow(MR.strings.pref_category_reading_mode) {
            ReadingMode.entries.map {
                FilterChip(
                    selected = it == readingMode,
                    enabled = isPageOtherInteractive,
                    onClick = { screenModel.onChangeReadingMode(it) },
                    label = { Text(stringResource(it.stringRes)) },
                )
            }
        }

        val orientation = remember(manga) { ReaderOrientation.fromPreference(manga?.readerOrientation?.toInt()) }
        SettingsChipRow(MR.strings.rotation_type) {
            ReaderOrientation.entries.map {
                FilterChip(
                    selected = it == orientation,
                    enabled = isPageOtherInteractive,
                    onClick = { screenModel.onChangeOrientation(it) },
                    label = { Text(stringResource(it.stringRes)) },
                )
            }
        }

        if (viewer is WebtoonViewer) {
            WebtoonViewerSettings(
                screenModel,
                // KMK -->
                readingMode,
                // KMK <--
            )
            // SY -->
            WebtoonWithGapsViewerSettings(screenModel)
            // SY <--
        } else {
            PagerViewerSettings(screenModel)
        }

        // KMK -->
        HeadingItem(KMR.strings.pref_spring_loaded_slider)
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = SettingsItemsPaddings.Horizontal,
                    top = 0.dp,
                    end = SettingsItemsPaddings.Horizontal,
                    bottom = SettingsItemsPaddings.Vertical,
                ),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ReaderPreferences.SpringLoadedSliderPosition.entries.forEach { position ->
                val selected = springLoadedSlider && springLoadedSliderPosition == position
                FilterChip(
                    selected = selected,
                    enabled = isPageOtherInteractive,
                    onClick = {
                        if (selected) {
                            screenModel.preferences.springLoadedSlider.set(false)
                        } else {
                            screenModel.preferences.springLoadedSliderPosition.set(position)
                            screenModel.preferences.springLoadedSlider.set(true)
                        }
                    },
                    label = { Text(stringResource(position.titleRes)) },
                    trailingIcon = {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .clickable(enabled = isPageOtherInteractive) {
                                    editingSliderPosition = position.effectiveFor(isWebtoonMode)
                                },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = stringResource(position.settingsTitleRes),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    },
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = SettingsItemsPaddings.Horizontal,
                    top = 0.dp,
                    end = SettingsItemsPaddings.Horizontal,
                    bottom = SettingsItemsPaddings.Vertical,
                ),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            SliderPresetStrings.forEachIndexed { index, stringRes ->
                FilterChip(
                    selected = activePresetIndex == index,
                    enabled = isPageOtherInteractive,
                    onClick = { activePresetPref.set(index) },
                    label = { Text(stringResource(stringRes)) },
                )
            }
        }
        SettingsChipRow(KMR.strings.pref_spring_loaded_slider_size) {
            ReaderPreferences.SpringLoadedSliderSize.entries.forEach { size ->
                FilterChip(
                    selected = springLoadedSliderSize == size,
                    enabled = isPageOtherInteractive,
                    onClick = { screenModel.preferences.springLoadedSliderSize.set(size) },
                    label = { Text(stringResource(size.titleRes)) },
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = isPageOtherInteractive) {
                    val nextMode = when (springLoadedSliderInvertMode) {
                        ReaderPreferences.SpringLoadedSliderInvertMode.AUTO ->
                            ReaderPreferences.SpringLoadedSliderInvertMode.ON
                        ReaderPreferences.SpringLoadedSliderInvertMode.ON ->
                            ReaderPreferences.SpringLoadedSliderInvertMode.OFF
                        ReaderPreferences.SpringLoadedSliderInvertMode.OFF ->
                            ReaderPreferences.SpringLoadedSliderInvertMode.AUTO
                    }
                    screenModel.preferences.springLoadedSliderInvertMode.set(nextMode)
                }
                .padding(
                    horizontal = SettingsItemsPaddings.Horizontal,
                    vertical = SettingsItemsPaddings.Vertical,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(KMR.strings.pref_spring_loaded_slider_invert),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = stringResource(springLoadedSliderInvertMode.titleRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    PreviewSliderItem(
        value = springLoadedSliderOpacity,
        valueRange = 10..100,
        steps = 8,
        label = stringResource(KMR.strings.pref_spring_loaded_slider_opacity),
        valueString = "$springLoadedSliderOpacity%",
        onChange = { screenModel.preferences.springLoadedSliderOpacity.set(it) },
        isActive = isOpacityInteracting,
        interactionSource = opacityInteraction,
    )
    // KMK <--
}

// KMK -->
private val PreviewBackgroundColor = Color.Black.copy(alpha = 0.35f)
private val PreviewTextColor = Color.White.copy(alpha = 0.55f)
private val PreviewPillColor = Color.White.copy(alpha = 0.10f)
private val PreviewActiveTrackColor = Color.White.copy(alpha = 0.50f)
private val PreviewInactiveTrackColor = Color.White.copy(alpha = 0.20f)
private val PreviewThumbColor = Color.White.copy(alpha = 0.65f)
private val PreviewTrackHeight = 4.dp
private val PreviewThumbDiameter = 14.dp
private val PreviewSliderHeight = 20.dp

@Composable
private fun PreviewSliderItem(
    value: Int,
    valueRange: IntProgression,
    steps: Int,
    label: String,
    valueString: String,
    onChange: (Int) -> Unit,
    isActive: Boolean,
    interactionSource: MutableInteractionSource,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    titleTrailing: (@Composable () -> Unit)? = null,
) {
    val activeBgModifier = if (isActive) {
        Modifier
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(PreviewBackgroundColor)
    } else {
        Modifier
    }
    val sliderColors = SliderDefaults.colors()
    SliderItem(
        value = value,
        valueRange = valueRange,
        steps = steps,
        label = label,
        valueString = valueString,
        onChange = onChange,
        pillColor = if (isActive) PreviewPillColor else MaterialTheme.colorScheme.surfaceContainerHighest,
        pillContentColor = if (isActive) PreviewTextColor else MaterialTheme.colorScheme.onSurface,
        titleColor = if (isActive) PreviewTextColor else Color.Unspecified,
        // Keep horizontal text/track alignment stable when the dark preview box appears.
        horizontalPadding = if (isActive) 16.dp else SettingsItemsPaddings.Horizontal,
        verticalPadding = if (isActive) 4.dp else SettingsItemsPaddings.Vertical,
        modifier = modifier.then(activeBgModifier),
        enabled = enabled,
        sliderModifier = if (isActive) Modifier.height(PreviewSliderHeight) else Modifier,
        sliderColors = sliderColors,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = interactionSource,
        titleTrailing = titleTrailing,
        thumb = {
            if (isActive) {
                Box(
                    modifier = Modifier
                        .size(PreviewThumbDiameter)
                        .background(PreviewThumbColor, CircleShape),
                )
            } else {
                SliderDefaults.Thumb(
                    interactionSource = interactionSource,
                    colors = sliderColors,
                    enabled = enabled,
                )
            }
        },
        track = { sliderState ->
            if (isActive) {
                SlimPreviewTrack(
                    sliderState = sliderState,
                    valueRange = valueRange,
                )
            } else {
                SliderDefaults.Track(
                    colors = sliderColors,
                    enabled = enabled,
                    sliderState = sliderState,
                )
            }
        },
    )
}

@Composable
private fun SlimPreviewTrack(
    sliderState: SliderState,
    valueRange: IntProgression,
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(PreviewTrackHeight),
    ) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(
            color = PreviewInactiveTrackColor,
            size = size,
            cornerRadius = radius,
        )
        val start = valueRange.first.toFloat()
        val end = valueRange.last.toFloat()
        val fraction = if (end > start) {
            ((sliderState.value - start) / (end - start)).coerceIn(0f, 1f)
        } else {
            0f
        }
        val activeWidth = size.width * fraction
        if (activeWidth > 0f) {
            drawRoundRect(
                color = PreviewActiveTrackColor,
                size = Size(activeWidth, size.height),
                cornerRadius = radius,
            )
        }
    }
}

private enum class ActiveSliderSetting {
    BottomOffset,
    SideOffset,
    LeftOffsetX,
    RightOffsetX,
    ButtonSpacing,
}

@Composable
private fun rememberSliderInteractionSource(
    slider: ActiveSliderSetting,
    activeSlider: ActiveSliderSetting?,
    onActiveChanged: (ActiveSliderSetting?) -> Unit,
): MutableInteractionSource {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isActive = isPressed || isDragged
    val currentActiveSlider by rememberUpdatedState(activeSlider)
    val currentOnActiveChanged by rememberUpdatedState(onActiveChanged)
    LaunchedEffect(isActive) {
        if (isActive) {
            currentOnActiveChanged(slider)
        } else if (currentActiveSlider == slider) {
            currentOnActiveChanged(null)
        }
    }
    return interactionSource
}

@Composable
private fun ParamResetToggleButton(
    currentValue: Int,
    defaultValue: Int,
    lastCustomValue: Int?,
    onToggle: () -> Unit,
    dimmed: Boolean = false,
    enabled: Boolean = true,
) {
    val canToggle = enabled && (currentValue != defaultValue || lastCustomValue != null)
    val iconTint = when {
        dimmed && !canToggle -> Color.White.copy(alpha = 0.25f)
        dimmed -> PreviewTextColor
        !canToggle -> MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA)
        currentValue == defaultValue -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable(enabled = canToggle, onClick = onToggle),
    ) {
        Icon(
            imageVector = Icons.Rounded.Refresh,
            contentDescription = stringResource(MR.strings.action_reset),
            tint = iconTint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun SpringLoadedSliderSettingsPage(
    screenModel: ReaderSettingsScreenModel,
    position: ReaderPreferences.SpringLoadedSliderPosition,
    onBack: () -> Unit,
    onPreviewChanged: (SpringLoadedSliderPreview) -> Unit,
    onStartDragPosition: () -> Unit,
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isVerticalPosition = position != ReaderPreferences.SpringLoadedSliderPosition.BOTTOM
    val orientationRes = if (isLandscape) {
        KMR.strings.pref_spring_loaded_slider_orientation_landscape
    } else {
        KMR.strings.pref_spring_loaded_slider_orientation_portrait
    }

    val activePresetPref = remember(position) {
        screenModel.preferences.springLoadedSliderActivePreset(position)
    }
    val activePresetIndex by activePresetPref.collectAsState()

    var activeSlider by remember { mutableStateOf<ActiveSliderSetting?>(null) }
    val lastCustomValues = remember {
        mutableStateMapOf<SliderCustomKey, Int>()
    }
    val currentOnPreviewChanged by rememberUpdatedState(onPreviewChanged)

    LaunchedEffect(activeSlider, position) {
        val preview = when (activeSlider) {
            null -> SpringLoadedSliderPreview.None
            ActiveSliderSetting.BottomOffset,
            ActiveSliderSetting.SideOffset,
            ActiveSliderSetting.ButtonSpacing,
            -> SpringLoadedSliderPreview.Normal(position)
            ActiveSliderSetting.LeftOffsetX -> SpringLoadedSliderPreview.PreviewPrevOffset(position)
            ActiveSliderSetting.RightOffsetX -> SpringLoadedSliderPreview.PreviewNextOffset(position)
        }
        currentOnPreviewChanged(preview)
    }
    DisposableEffect(Unit) {
        onDispose { currentOnPreviewChanged(SpringLoadedSliderPreview.None) }
    }

    val otherItemAlpha by animateFloatAsState(
        targetValue = if (activeSlider != null) 0f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "sliderSettingsOtherItemAlpha",
    )
    val otherItemsInteractive = activeSlider == null && otherItemAlpha > 0.05f

    fun isSliderInteractive(slider: ActiveSliderSetting): Boolean {
        return activeSlider == null || activeSlider == slider || otherItemAlpha > 0.05f
    }

    fun sliderAlpha(slider: ActiveSliderSetting): Float {
        return if (activeSlider == null || activeSlider == slider) 1f else otherItemAlpha
    }

    fun sliderModifier(slider: ActiveSliderSetting): Modifier {
        val interactive = isSliderInteractive(slider)
        return Modifier
            .graphicsLayer { alpha = sliderAlpha(slider) }
            .blockPointerInput(!interactive)
    }

    Row(
        modifier = Modifier
            .clickable(enabled = otherItemsInteractive, onClick = onBack)
            .fillMaxWidth()
            .graphicsLayer { alpha = otherItemAlpha }
            .blockPointerInput(!otherItemsInteractive)
            .padding(
                horizontal = SettingsItemsPaddings.Horizontal,
                vertical = SettingsItemsPaddings.Vertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = null,
        )
        Text(
            text = "${stringResource(position.settingsTitleRes)} (${stringResource(orientationRes)})",
            style = MaterialTheme.typography.titleMedium,
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = otherItemAlpha }
            .blockPointerInput(!otherItemsInteractive)
            .padding(
                start = SettingsItemsPaddings.Horizontal,
                top = 0.dp,
                end = SettingsItemsPaddings.Horizontal,
                bottom = SettingsItemsPaddings.Vertical,
            ),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        SliderPresetStrings.forEachIndexed { index, stringRes ->
            FilterChip(
                selected = activePresetIndex == index,
                enabled = otherItemsInteractive,
                onClick = { activePresetPref.set(index) },
                label = { Text(stringResource(stringRes)) },
            )
        }
    }

    Button(
        onClick = onStartDragPosition,
        enabled = otherItemsInteractive,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = otherItemAlpha }
            .blockPointerInput(!otherItemsInteractive)
            .padding(
                horizontal = SettingsItemsPaddings.Horizontal,
                vertical = 4.dp,
            ),
    ) {
        Icon(
            imageVector = Icons.Rounded.DragHandle,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = stringResource(KMR.strings.pref_spring_loaded_slider_drag_position))
    }

    val syncVertical by screenModel.preferences.springLoadedSliderSyncVertical.collectAsState()

    fun writeParam(setter: ReaderPreferences.SpringLoadedSliderModePrefs.() -> Unit) {
        screenModel.preferences.setSpringLoadedSliderParam(position, isLandscape, activePresetIndex, setter)
    }

    fun recordLastCustom(param: ActiveSliderSetting, value: Int) {
        if (syncVertical && isVerticalPosition) {
            lastCustomValues[
                SliderCustomKey(
                    isLandscape,
                    ReaderPreferences.SpringLoadedSliderPosition.LEFT,
                    param,
                    activePresetIndex,
                ),
            ] = value
            lastCustomValues[
                SliderCustomKey(
                    isLandscape,
                    ReaderPreferences.SpringLoadedSliderPosition.RIGHT,
                    param,
                    activePresetIndex,
                ),
            ] = value
        } else {
            lastCustomValues[SliderCustomKey(isLandscape, position, param, activePresetIndex)] = value
        }
    }

    fun toggleParamDefault(
        param: ActiveSliderSetting,
        currentValue: Int,
        defaultValue: Int,
        setter: ReaderPreferences.SpringLoadedSliderModePrefs.(Int) -> Unit,
    ) {
        val lastCustom = lastCustomValues[SliderCustomKey(isLandscape, position, param, activePresetIndex)]
        if (currentValue != defaultValue) {
            recordLastCustom(param, currentValue)
            writeParam { setter(defaultValue) }
        } else if (lastCustom != null) {
            writeParam { setter(lastCustom) }
        }
    }

    if (isVerticalPosition) {
        Box(
            modifier = Modifier
                .graphicsLayer { alpha = otherItemAlpha }
                .blockPointerInput(!otherItemsInteractive),
        ) {
            CheckboxItem(
                label = stringResource(KMR.strings.pref_spring_loaded_slider_sync_vertical),
                checked = syncVertical,
                onClick = {
                    if (!otherItemsInteractive) return@CheckboxItem
                    val newValue = !syncVertical
                    screenModel.preferences.springLoadedSliderSyncVertical.set(newValue)
                    if (newValue) {
                        screenModel.preferences.syncVerticalSpringLoadedSliderParams(
                            position,
                            isLandscape,
                            activePresetIndex,
                        )
                        val targetPosition = if (position == ReaderPreferences.SpringLoadedSliderPosition.LEFT) {
                            ReaderPreferences.SpringLoadedSliderPosition.RIGHT
                        } else {
                            ReaderPreferences.SpringLoadedSliderPosition.LEFT
                        }
                        ActiveSliderSetting.entries.forEach { param ->
                            val saved = lastCustomValues[
                                SliderCustomKey(isLandscape, position, param, activePresetIndex),
                            ]
                            if (saved != null) {
                                lastCustomValues[
                                    SliderCustomKey(isLandscape, targetPosition, param, activePresetIndex),
                                ] = saved
                            } else {
                                lastCustomValues.remove(
                                    SliderCustomKey(isLandscape, targetPosition, param, activePresetIndex),
                                )
                            }
                        }
                    }
                },
            )
        }
    }

    key(position, isLandscape, activePresetIndex) {
        val sliderPrefs = remember(position, isLandscape, activePresetIndex) {
            screenModel.preferences.springLoadedSliderPrefs(position, isLandscape, activePresetIndex)
        }
        val springLoadedSliderBottomOffset by sliderPrefs.bottomOffset.collectAsState()
        val springLoadedSliderSideOffset by sliderPrefs.sideOffset.collectAsState()
        val springLoadedSliderLeftOffsetX by sliderPrefs.leftOffsetX.collectAsState()
        val springLoadedSliderRightOffsetX by sliderPrefs.rightOffsetX.collectAsState()
        val springLoadedSliderButtonSpacing by sliderPrefs.buttonSpacing.collectAsState()

        val sideOffsetLabelRes = when (position) {
            ReaderPreferences.SpringLoadedSliderPosition.BOTTOM ->
                KMR.strings.pref_spring_loaded_slider_horizontal_position
            ReaderPreferences.SpringLoadedSliderPosition.LEFT ->
                KMR.strings.pref_spring_loaded_slider_left_edge_distance
            ReaderPreferences.SpringLoadedSliderPosition.RIGHT ->
                KMR.strings.pref_spring_loaded_slider_right_edge_distance
        }
        val prevOffsetLabelRes = if (isVerticalPosition) {
            KMR.strings.pref_spring_loaded_slider_up_swipe_offset
        } else {
            KMR.strings.pref_spring_loaded_slider_left_swipe_offset
        }
        val nextOffsetLabelRes = if (isVerticalPosition) {
            KMR.strings.pref_spring_loaded_slider_down_swipe_offset
        } else {
            KMR.strings.pref_spring_loaded_slider_right_swipe_offset
        }

        val bottomOffsetRange = 0..100
        val sideOffsetRange = 0..100

        val bottomOffsetInteraction = rememberSliderInteractionSource(
            slider = ActiveSliderSetting.BottomOffset,
            activeSlider = activeSlider,
            onActiveChanged = { activeSlider = it },
        )
        PreviewSliderItem(
            value = springLoadedSliderBottomOffset,
            valueRange = bottomOffsetRange,
            steps = 99,
            label = stringResource(KMR.strings.pref_spring_loaded_slider_bottom_offset),
            valueString = "$springLoadedSliderBottomOffset%",
            onChange = { writeParam { bottomOffset.set(it) } },
            isActive = activeSlider == ActiveSliderSetting.BottomOffset,
            modifier = sliderModifier(ActiveSliderSetting.BottomOffset),
            enabled = isSliderInteractive(ActiveSliderSetting.BottomOffset),
            onValueChangeFinished = {
                if (activeSlider == ActiveSliderSetting.BottomOffset) activeSlider = null
            },
            interactionSource = bottomOffsetInteraction,
            titleTrailing = {
                ParamResetToggleButton(
                    currentValue = springLoadedSliderBottomOffset,
                    defaultValue = sliderPrefs.defaultBottomOffset,
                    lastCustomValue = lastCustomValues[
                        SliderCustomKey(isLandscape, position, ActiveSliderSetting.BottomOffset, activePresetIndex),
                    ],
                    onToggle = {
                        toggleParamDefault(
                            param = ActiveSliderSetting.BottomOffset,
                            currentValue = springLoadedSliderBottomOffset,
                            defaultValue = sliderPrefs.defaultBottomOffset,
                            setter = { bottomOffset.set(it) },
                        )
                    },
                    dimmed = activeSlider == ActiveSliderSetting.BottomOffset,
                    enabled = isSliderInteractive(ActiveSliderSetting.BottomOffset),
                )
            },
        )

        val sideOffsetInteraction = rememberSliderInteractionSource(
            slider = ActiveSliderSetting.SideOffset,
            activeSlider = activeSlider,
            onActiveChanged = { activeSlider = it },
        )
        PreviewSliderItem(
            value = springLoadedSliderSideOffset,
            valueRange = sideOffsetRange,
            steps = 99,
            label = stringResource(sideOffsetLabelRes),
            valueString = "$springLoadedSliderSideOffset%",
            onChange = { writeParam { sideOffset.set(it) } },
            isActive = activeSlider == ActiveSliderSetting.SideOffset,
            modifier = sliderModifier(ActiveSliderSetting.SideOffset),
            enabled = isSliderInteractive(ActiveSliderSetting.SideOffset),
            onValueChangeFinished = {
                if (activeSlider == ActiveSliderSetting.SideOffset) activeSlider = null
            },
            interactionSource = sideOffsetInteraction,
            titleTrailing = {
                ParamResetToggleButton(
                    currentValue = springLoadedSliderSideOffset,
                    defaultValue = sliderPrefs.defaultSideOffset,
                    lastCustomValue = lastCustomValues[
                        SliderCustomKey(isLandscape, position, ActiveSliderSetting.SideOffset, activePresetIndex),
                    ],
                    onToggle = {
                        toggleParamDefault(
                            param = ActiveSliderSetting.SideOffset,
                            currentValue = springLoadedSliderSideOffset,
                            defaultValue = sliderPrefs.defaultSideOffset,
                            setter = { sideOffset.set(it) },
                        )
                    },
                    dimmed = activeSlider == ActiveSliderSetting.SideOffset,
                    enabled = isSliderInteractive(ActiveSliderSetting.SideOffset),
                )
            },
        )

        val leftOffsetInteraction = rememberSliderInteractionSource(
            slider = ActiveSliderSetting.LeftOffsetX,
            activeSlider = activeSlider,
            onActiveChanged = { activeSlider = it },
        )
        PreviewSliderItem(
            value = springLoadedSliderLeftOffsetX,
            valueRange = -100..100,
            steps = 0,
            label = stringResource(prevOffsetLabelRes),
            valueString = "${springLoadedSliderLeftOffsetX}dp",
            onChange = { writeParam { leftOffsetX.set(it) } },
            isActive = activeSlider == ActiveSliderSetting.LeftOffsetX,
            modifier = sliderModifier(ActiveSliderSetting.LeftOffsetX),
            enabled = isSliderInteractive(ActiveSliderSetting.LeftOffsetX),
            onValueChangeFinished = {
                if (activeSlider == ActiveSliderSetting.LeftOffsetX) activeSlider = null
            },
            interactionSource = leftOffsetInteraction,
            titleTrailing = {
                ParamResetToggleButton(
                    currentValue = springLoadedSliderLeftOffsetX,
                    defaultValue = ReaderPreferences.SLIDER_LEFT_OFFSET_X_DEFAULT,
                    lastCustomValue = lastCustomValues[
                        SliderCustomKey(isLandscape, position, ActiveSliderSetting.LeftOffsetX, activePresetIndex),
                    ],
                    onToggle = {
                        toggleParamDefault(
                            param = ActiveSliderSetting.LeftOffsetX,
                            currentValue = springLoadedSliderLeftOffsetX,
                            defaultValue = ReaderPreferences.SLIDER_LEFT_OFFSET_X_DEFAULT,
                            setter = { leftOffsetX.set(it) },
                        )
                    },
                    dimmed = activeSlider == ActiveSliderSetting.LeftOffsetX,
                    enabled = isSliderInteractive(ActiveSliderSetting.LeftOffsetX),
                )
            },
        )

        val rightOffsetInteraction = rememberSliderInteractionSource(
            slider = ActiveSliderSetting.RightOffsetX,
            activeSlider = activeSlider,
            onActiveChanged = { activeSlider = it },
        )
        PreviewSliderItem(
            value = springLoadedSliderRightOffsetX,
            valueRange = -100..100,
            steps = 0,
            label = stringResource(nextOffsetLabelRes),
            valueString = "${springLoadedSliderRightOffsetX}dp",
            onChange = { writeParam { rightOffsetX.set(it) } },
            isActive = activeSlider == ActiveSliderSetting.RightOffsetX,
            modifier = sliderModifier(ActiveSliderSetting.RightOffsetX),
            enabled = isSliderInteractive(ActiveSliderSetting.RightOffsetX),
            onValueChangeFinished = {
                if (activeSlider == ActiveSliderSetting.RightOffsetX) activeSlider = null
            },
            interactionSource = rightOffsetInteraction,
            titleTrailing = {
                ParamResetToggleButton(
                    currentValue = springLoadedSliderRightOffsetX,
                    defaultValue = ReaderPreferences.SLIDER_RIGHT_OFFSET_X_DEFAULT,
                    lastCustomValue = lastCustomValues[
                        SliderCustomKey(isLandscape, position, ActiveSliderSetting.RightOffsetX, activePresetIndex),
                    ],
                    onToggle = {
                        toggleParamDefault(
                            param = ActiveSliderSetting.RightOffsetX,
                            currentValue = springLoadedSliderRightOffsetX,
                            defaultValue = ReaderPreferences.SLIDER_RIGHT_OFFSET_X_DEFAULT,
                            setter = { rightOffsetX.set(it) },
                        )
                    },
                    dimmed = activeSlider == ActiveSliderSetting.RightOffsetX,
                    enabled = isSliderInteractive(ActiveSliderSetting.RightOffsetX),
                )
            },
        )

        val buttonSpacingInteraction = rememberSliderInteractionSource(
            slider = ActiveSliderSetting.ButtonSpacing,
            activeSlider = activeSlider,
            onActiveChanged = { activeSlider = it },
        )
        PreviewSliderItem(
            value = springLoadedSliderButtonSpacing,
            valueRange = ReaderPreferences.SLIDER_BUTTON_SPACING_RANGE,
            steps = 0,
            label = stringResource(KMR.strings.pref_spring_loaded_slider_button_spacing),
            valueString = "${springLoadedSliderButtonSpacing}dp",
            onChange = { writeParam { buttonSpacing.set(it) } },
            isActive = activeSlider == ActiveSliderSetting.ButtonSpacing,
            modifier = sliderModifier(ActiveSliderSetting.ButtonSpacing),
            enabled = isSliderInteractive(ActiveSliderSetting.ButtonSpacing),
            onValueChangeFinished = {
                if (activeSlider == ActiveSliderSetting.ButtonSpacing) activeSlider = null
            },
            interactionSource = buttonSpacingInteraction,
            titleTrailing = {
                ParamResetToggleButton(
                    currentValue = springLoadedSliderButtonSpacing,
                    defaultValue = ReaderPreferences.SLIDER_BUTTON_SPACING_DEFAULT,
                    lastCustomValue = lastCustomValues[
                        SliderCustomKey(isLandscape, position, ActiveSliderSetting.ButtonSpacing, activePresetIndex),
                    ],
                    onToggle = {
                        toggleParamDefault(
                            param = ActiveSliderSetting.ButtonSpacing,
                            currentValue = springLoadedSliderButtonSpacing,
                            defaultValue = ReaderPreferences.SLIDER_BUTTON_SPACING_DEFAULT,
                            setter = { buttonSpacing.set(it) },
                        )
                    },
                    dimmed = activeSlider == ActiveSliderSetting.ButtonSpacing,
                    enabled = isSliderInteractive(ActiveSliderSetting.ButtonSpacing),
                )
            },
        )
    }
}
// KMK <--

@Composable
private fun PagerViewerSettings(screenModel: ReaderSettingsScreenModel) {
    HeadingItem(MR.strings.pager_viewer)

    val navigationModePager by screenModel.preferences.navigationModePager.collectAsState()
    val pagerNavInverted by screenModel.preferences.pagerNavInverted.collectAsState()
    TapZonesItems(
        selected = navigationModePager,
        onSelect = screenModel.preferences.navigationModePager::set,
        invertMode = pagerNavInverted,
        onSelectInvertMode = screenModel.preferences.pagerNavInverted::set,
    )

    val imageScaleType by screenModel.preferences.imageScaleType.collectAsState()
    SettingsChipRow(MR.strings.pref_image_scale_type) {
        ReaderPreferences.ImageScaleType.mapIndexed { index, it ->
            FilterChip(
                selected = imageScaleType == index + 1,
                onClick = { screenModel.preferences.imageScaleType.set(index + 1) },
                label = { Text(stringResource(it)) },
            )
        }
    }

    val zoomStart by screenModel.preferences.zoomStart.collectAsState()
    SettingsChipRow(MR.strings.pref_zoom_start) {
        ReaderPreferences.ZoomStart.mapIndexed { index, it ->
            FilterChip(
                selected = zoomStart == index + 1,
                onClick = { screenModel.preferences.zoomStart.set(index + 1) },
                label = { Text(stringResource(it)) },
            )
        }
    }

    // SY -->
    val pageLayout by screenModel.preferences.pageLayout.collectAsState()
    SettingsChipRow(SYMR.strings.page_layout) {
        ReaderPreferences.PageLayouts.mapIndexed { index, it ->
            FilterChip(
                selected = pageLayout == index,
                onClick = { screenModel.preferences.pageLayout.set(index) },
                label = { Text(stringResource(it)) },
            )
        }
    }
    // SY <--

    // KMK -->
    CheckboxItem(
        label = stringResource(KMR.strings.pref_viewer_nav_smaller_tap_zone),
        pref = screenModel.preferences.smallerTapZone,
    )
    // KMK <--

    CheckboxItem(
        label = stringResource(MR.strings.pref_crop_borders),
        pref = screenModel.preferences.cropBorders,
    )

    // KMK -->
    if (imageScaleType in ReaderPreferences.zoomWideImagesAllowedList) {
        // KMK <--
        CheckboxItem(
            label = stringResource(MR.strings.pref_landscape_zoom),
            pref = screenModel.preferences.landscapeZoom,
        )
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_navigate_pan),
        pref = screenModel.preferences.navigateToPan,
    )

    val dualPageSplitPaged by screenModel.preferences.dualPageSplitPaged.collectAsState()
    CheckboxItem(
        label = stringResource(MR.strings.pref_dual_page_split),
        pref = screenModel.preferences.dualPageSplitPaged,
    )

    if (dualPageSplitPaged) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_dual_page_invert),
            pref = screenModel.preferences.dualPageInvertPaged,
        )
    }

    val dualPageRotateToFit by screenModel.preferences.dualPageRotateToFit.collectAsState()
    CheckboxItem(
        label = stringResource(MR.strings.pref_page_rotate),
        pref = screenModel.preferences.dualPageRotateToFit,
    )

    if (dualPageRotateToFit) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_page_rotate_invert),
            pref = screenModel.preferences.dualPageRotateToFitInvert,
        )
    }

    // SY -->
    CheckboxItem(
        label = stringResource(MR.strings.pref_page_transitions),
        pref = screenModel.preferences.pageTransitionsPager,
    )

    CheckboxItem(
        label = stringResource(SYMR.strings.invert_double_pages),
        pref = screenModel.preferences.invertDoublePages,
    )

    // KMK -->
    CheckboxItem(
        label = stringResource(KMR.strings.pref_paged_disable_zoom_in),
        pref = screenModel.preferences.pagedDisableZoomIn,
    )
    val pagedDisableZoomIn by screenModel.preferences.pagedDisableZoomIn.collectAsState()
    if (!pagedDisableZoomIn) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_double_tap_zoom),
            pref = screenModel.preferences.pagedDoubleTapZoomEnabled,
        )
    }
    // KMK <--

    val centerMarginType by screenModel.preferences.centerMarginType.collectAsState()
    SettingsChipRow(SYMR.strings.pref_center_margin) {
        ReaderPreferences.CenterMarginTypes.mapIndexed { index, it ->
            FilterChip(
                selected = centerMarginType == index,
                onClick = { screenModel.preferences.centerMarginType.set(index) },
                label = { Text(stringResource(it)) },
            )
        }
    }
    // SY <--
}

@Composable
private fun WebtoonViewerSettings(
    screenModel: ReaderSettingsScreenModel,
    // KMK -->
    readingMode: ReadingMode,
    // KMK <--
) {
    val numberFormat = remember { NumberFormat.getPercentInstance() }

    HeadingItem(MR.strings.webtoon_viewer)

    val navigationModeWebtoon by screenModel.preferences.navigationModeWebtoon.collectAsState()
    val webtoonNavInverted by screenModel.preferences.webtoonNavInverted.collectAsState()
    TapZonesItems(
        selected = navigationModeWebtoon,
        onSelect = screenModel.preferences.navigationModeWebtoon::set,
        invertMode = webtoonNavInverted,
        onSelectInvertMode = screenModel.preferences.webtoonNavInverted::set,
    )

    // KMK -->
    val webtoonScaleTypePref = screenModel.preferences.webtoonScaleType
    val webtoonScaleType by webtoonScaleTypePref.collectAsState()
    val webtoonSmartScaleLongStripGap = screenModel.preferences.longStripGapSmartScale.get()
    if (readingMode != ReadingMode.CONTINUOUS_VERTICAL || webtoonSmartScaleLongStripGap) {
        SettingsChipRow(KMR.strings.pref_webtoon_scale_type) {
            ReaderPreferences.WebtoonScaleType.entries.forEach { scaleType ->
                FilterChip(
                    selected = webtoonScaleType == scaleType,
                    onClick = { webtoonScaleTypePref.set(scaleType) },
                    label = { Text(stringResource(scaleType.titleRes)) },
                )
            }
        }
    }
    // KMK <--

    val webtoonSidePadding by screenModel.preferences.webtoonSidePadding.collectAsState()
    SliderItem(
        value = webtoonSidePadding,
        valueRange = ReaderPreferences.let { it.WEBTOON_PADDING_MIN..it.WEBTOON_PADDING_MAX },
        label = stringResource(MR.strings.pref_webtoon_side_padding),
        valueString = numberFormat.format(webtoonSidePadding / 100f),
        onChange = {
            screenModel.preferences.webtoonSidePadding.set(it)
        },
        pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )

    // KMK -->
    CheckboxItem(
        label = stringResource(KMR.strings.pref_viewer_nav_smaller_tap_zone),
        pref = screenModel.preferences.smallerTapZone,
    )
    // KMK <--

    CheckboxItem(
        label = stringResource(MR.strings.pref_crop_borders),
        pref = screenModel.preferences.cropBordersWebtoon,
    )

    // SY -->
    CheckboxItem(
        label = stringResource(SYMR.strings.pref_smooth_scroll),
        pref = screenModel.preferences.smoothAutoScroll,
    )

    CheckboxItem(
        label = stringResource(MR.strings.pref_page_transitions),
        pref = screenModel.preferences.pageTransitionsWebtoon,
    )
    // SY <--

    val dualPageSplitWebtoon by screenModel.preferences.dualPageSplitWebtoon.collectAsState()
    CheckboxItem(
        label = stringResource(MR.strings.pref_dual_page_split),
        pref = screenModel.preferences.dualPageSplitWebtoon,
    )

    if (dualPageSplitWebtoon) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_dual_page_invert),
            pref = screenModel.preferences.dualPageInvertWebtoon,
        )
    }

    val dualPageRotateToFitWebtoon by screenModel.preferences.dualPageRotateToFitWebtoon.collectAsState()
    CheckboxItem(
        label = stringResource(MR.strings.pref_page_rotate),
        pref = screenModel.preferences.dualPageRotateToFitWebtoon,
    )

    if (dualPageRotateToFitWebtoon) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_page_rotate_invert),
            pref = screenModel.preferences.dualPageRotateToFitInvertWebtoon,
        )
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_double_tap_zoom),
        pref = screenModel.preferences.webtoonDoubleTapZoomEnabled,
    )
    // KMK -->
    CheckboxItem(
        label = stringResource(KMR.strings.pref_pinch_to_zoom),
        pref = screenModel.preferences.webtoonPinchToZoomEnabled,
    )
    // KMK <--
    CheckboxItem(
        label = stringResource(MR.strings.pref_webtoon_disable_zoom_out),
        pref = screenModel.preferences.webtoonDisableZoomOut,
    )
}

// SY -->
@Composable
private fun WebtoonWithGapsViewerSettings(screenModel: ReaderSettingsScreenModel) {
    HeadingItem(MR.strings.vertical_plus_viewer)

    CheckboxItem(
        label = stringResource(MR.strings.pref_crop_borders),
        pref = screenModel.preferences.cropBordersContinuousVertical,
    )
}
// SY <--

@Composable
private fun TapZonesItems(
    selected: Int,
    onSelect: (Int) -> Unit,
    invertMode: ReaderPreferences.TappingInvertMode,
    onSelectInvertMode: (ReaderPreferences.TappingInvertMode) -> Unit,
) {
    SettingsChipRow(MR.strings.pref_viewer_nav) {
        ReaderPreferences.TapZones.mapIndexed { index, it ->
            FilterChip(
                selected = selected == index,
                onClick = { onSelect(index) },
                label = { Text(stringResource(it)) },
            )
        }
    }

    if (selected != 5) {
        SettingsChipRow(MR.strings.pref_read_with_tapping_inverted) {
            ReaderPreferences.TappingInvertMode.entries.map {
                FilterChip(
                    selected = it == invertMode,
                    onClick = { onSelectInvertMode(it) },
                    label = { Text(stringResource(it.titleRes)) },
                )
            }
        }
    }
}
