package eu.kanade.presentation.reader.components

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.SpringLoadedSliderPosition

private const val TAG = "SpringSlider"

enum class SliderPreviewState {
    None,
    Normal,
    PreviewPrevOffset,
    PreviewNextOffset,
}

sealed interface SpringLoadedSliderPreview {
    val positionOrNull: SpringLoadedSliderPosition?
        get() = null
    val state: SliderPreviewState

    data object None : SpringLoadedSliderPreview {
        override val state: SliderPreviewState = SliderPreviewState.None
    }

    data class Normal(val position: SpringLoadedSliderPosition) : SpringLoadedSliderPreview {
        override val positionOrNull: SpringLoadedSliderPosition = position
        override val state: SliderPreviewState = SliderPreviewState.Normal
    }

    data class PreviewPrevOffset(val position: SpringLoadedSliderPosition) : SpringLoadedSliderPreview {
        override val positionOrNull: SpringLoadedSliderPosition = position
        override val state: SliderPreviewState = SliderPreviewState.PreviewPrevOffset
    }

    data class PreviewNextOffset(val position: SpringLoadedSliderPosition) : SpringLoadedSliderPreview {
        override val positionOrNull: SpringLoadedSliderPosition = position
        override val state: SliderPreviewState = SliderPreviewState.PreviewNextOffset
    }
}

data class SpringLoadedSliderBounds(
    val maxBottomOffsetDp: Float,
    val maxSideOffsetDp: Float,
)

fun computeSpringLoadedSliderBounds(
    position: SpringLoadedSliderPosition,
    buttonSpacingDp: Int,
    buttonSizeDp: Int = ReaderPreferences.SpringLoadedSliderSize.MEDIUM.buttonSizeDp,
    iconSizeDp: Int = ReaderPreferences.SpringLoadedSliderSize.MEDIUM.iconSizeDp,
    containerWidthDp: Float,
    containerHeightDp: Float,
    topSafeInsetDp: Float,
    bottomSafeInsetDp: Float,
    leftSafeInsetDp: Float = 0f,
    rightSafeInsetDp: Float = 0f,
): SpringLoadedSliderBounds {
    val isVertical = position != SpringLoadedSliderPosition.BOTTOM
    val clampedSpacing = buttonSpacingDp.coerceIn(ReaderPreferences.SLIDER_BUTTON_SPACING_RANGE)
    val centerDistance = (buttonSizeDp + clampedSpacing).coerceAtLeast(iconSizeDp / 2)
    val mainAxisSizeDp = if (clampedSpacing >= 0) {
        buttonSizeDp * 2 + clampedSpacing
    } else {
        (centerDistance + iconSizeDp).coerceAtLeast(buttonSizeDp)
    }
    val sliderWidthDp = if (isVertical) buttonSizeDp.toFloat() else mainAxisSizeDp.toFloat()
    val sliderHeightDp = if (isVertical) mainAxisSizeDp.toFloat() else buttonSizeDp.toFloat()

    val maxBottomOffsetDp = (containerHeightDp - topSafeInsetDp - bottomSafeInsetDp - sliderHeightDp)
        .coerceAtLeast(0f)
    val maxSideOffsetDp = when (position) {
        SpringLoadedSliderPosition.BOTTOM ->
            (containerWidthDp - leftSafeInsetDp - rightSafeInsetDp - sliderWidthDp).coerceAtLeast(0f)
        SpringLoadedSliderPosition.LEFT ->
            (containerWidthDp / 2f - leftSafeInsetDp - sliderWidthDp).coerceAtLeast(0f)
        SpringLoadedSliderPosition.RIGHT ->
            (containerWidthDp / 2f - rightSafeInsetDp - sliderWidthDp).coerceAtLeast(0f)
    }

    return SpringLoadedSliderBounds(
        maxBottomOffsetDp = maxBottomOffsetDp,
        maxSideOffsetDp = maxSideOffsetDp,
    )
}

private enum class SliderMode {
    Static,
    PrevActive,
    NextActive,
}

private enum class ButtonSlot {
    Start,
    End,
}

private enum class TriangleDirection {
    Left,
    Right,
    Up,
    Down,
}

private const val CAPSULE_ALPHA = 0.04f
private const val HIGHLIGHTED_CAPSULE_ALPHA = 0.16f
private const val LOCKED_ALPHA = 0.15f
private const val PREVIEW_GHOST_ALPHA = 0.25f

@Composable
fun SpringLoadedPageSlider(
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    modifier: Modifier = Modifier,
    position: SpringLoadedSliderPosition = SpringLoadedSliderPosition.BOTTOM,
    bottomOffsetPercent: Int = 10,
    sideOffsetPercent: Int = 50,
    leftOffsetXDp: Int = ReaderPreferences.SLIDER_LEFT_OFFSET_X_DEFAULT,
    rightOffsetXDp: Int = ReaderPreferences.SLIDER_RIGHT_OFFSET_X_DEFAULT,
    buttonSpacingDp: Int = ReaderPreferences.SLIDER_BUTTON_SPACING_DEFAULT,
    buttonSizeDp: Int = ReaderPreferences.SpringLoadedSliderSize.MEDIUM.buttonSizeDp,
    iconSizeDp: Int = ReaderPreferences.SpringLoadedSliderSize.MEDIUM.iconSizeDp,
    opacityPercent: Int = 100,
    previewState: SliderPreviewState = SliderPreviewState.None,
    highlighted: Boolean = false,
    interactive: Boolean = true,
    inverted: Boolean = false,
    containerWidthDp: Float = 0f,
    containerHeightDp: Float = 0f,
    topSafeInsetDp: Float = 0f,
    bottomSafeInsetDp: Float = 0f,
    leftSafeInsetDp: Float = 0f,
    rightSafeInsetDp: Float = 0f,
) {
    val haptic = LocalHapticFeedback.current
    val currentOnPreviousPage by rememberUpdatedState(onPreviousPage)
    val currentOnNextPage by rememberUpdatedState(onNextPage)
    val currentPreviewState by rememberUpdatedState(previewState)
    val currentInteractive by rememberUpdatedState(interactive)
    val currentInverted by rememberUpdatedState(inverted)

    var mode by remember { mutableStateOf(SliderMode.Static) }
    var lockedSlot by remember { mutableStateOf<ButtonSlot?>(null) }
    var containerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var staticCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val isVertical = position != SpringLoadedSliderPosition.BOTTOM
    val clampedSpacing = buttonSpacingDp.coerceIn(ReaderPreferences.SLIDER_BUTTON_SPACING_RANGE)
    val centerDistance = (buttonSizeDp + clampedSpacing).coerceAtLeast(iconSizeDp / 2)
    val mainAxisSizeDp = if (clampedSpacing >= 0) {
        buttonSizeDp * 2 + clampedSpacing
    } else {
        (centerDistance + iconSizeDp).coerceAtLeast(buttonSizeDp)
    }
    val sliderWidthDp = if (isVertical) buttonSizeDp else mainAxisSizeDp
    val sliderHeightDp = if (isVertical) mainAxisSizeDp else buttonSizeDp

    val effectiveMode = when (previewState) {
        SliderPreviewState.None -> mode
        SliderPreviewState.Normal -> SliderMode.Static
        SliderPreviewState.PreviewPrevOffset -> SliderMode.PrevActive
        SliderPreviewState.PreviewNextOffset -> SliderMode.NextActive
    }
    val effectiveLockedSlot = when (previewState) {
        SliderPreviewState.None -> lockedSlot
        SliderPreviewState.Normal -> null
        SliderPreviewState.PreviewPrevOffset -> ButtonSlot.Start
        SliderPreviewState.PreviewNextOffset -> ButtonSlot.End
    }
    val showStaticGhost = previewState == SliderPreviewState.PreviewPrevOffset ||
        previewState == SliderPreviewState.PreviewNextOffset

    val opacityScale = opacityPercent.coerceIn(10, 100) / 100f
    val basePrimaryColor = MaterialTheme.colorScheme.primary
    val primaryColor = basePrimaryColor.copy(alpha = opacityScale)
    val baseCapsuleAlpha = if (highlighted) HIGHLIGHTED_CAPSULE_ALPHA else CAPSULE_ALPHA
    val baseCapsuleColor = MaterialTheme.colorScheme.onSurface.copy(alpha = baseCapsuleAlpha)
    val capsuleColor = baseCapsuleColor.copy(alpha = baseCapsuleAlpha * opacityScale)

    val bounds = computeSpringLoadedSliderBounds(
        position = position,
        buttonSpacingDp = buttonSpacingDp,
        buttonSizeDp = buttonSizeDp,
        iconSizeDp = iconSizeDp,
        containerWidthDp = containerWidthDp,
        containerHeightDp = containerHeightDp,
        topSafeInsetDp = topSafeInsetDp,
        bottomSafeInsetDp = bottomSafeInsetDp,
        leftSafeInsetDp = leftSafeInsetDp,
        rightSafeInsetDp = rightSafeInsetDp,
    )

    val actualBottomOffsetDp = bounds.maxBottomOffsetDp * (bottomOffsetPercent.coerceIn(0, 100) / 100f)
    val actualSideOffsetDp = bounds.maxSideOffsetDp * (sideOffsetPercent.coerceIn(0, 100) / 100f)
    val bottomBaseOffsetX = ((sideOffsetPercent.coerceIn(0, 100) / 100f) - 0.5f) * bounds.maxSideOffsetDp

    val staticOffsetX = when (position) {
        SpringLoadedSliderPosition.BOTTOM -> bottomBaseOffsetX.dp
        SpringLoadedSliderPosition.LEFT -> actualSideOffsetDp.dp
        SpringLoadedSliderPosition.RIGHT -> (-actualSideOffsetDp).dp
    }
    val staticOffsetY = (-actualBottomOffsetDp).dp

    val offsetX = when (position) {
        SpringLoadedSliderPosition.BOTTOM -> when (effectiveMode) {
            SliderMode.Static -> bottomBaseOffsetX.dp
            SliderMode.PrevActive -> (bottomBaseOffsetX + leftOffsetXDp).dp
            SliderMode.NextActive -> (bottomBaseOffsetX + rightOffsetXDp).dp
        }
        SpringLoadedSliderPosition.LEFT -> actualSideOffsetDp.dp
        SpringLoadedSliderPosition.RIGHT -> (-actualSideOffsetDp).dp
    }
    val offsetY = when (position) {
        SpringLoadedSliderPosition.BOTTOM -> (-actualBottomOffsetDp).dp
        SpringLoadedSliderPosition.LEFT, SpringLoadedSliderPosition.RIGHT -> when (effectiveMode) {
            SliderMode.Static -> (-actualBottomOffsetDp).dp
            SliderMode.PrevActive -> (-actualBottomOffsetDp + leftOffsetXDp).dp
            SliderMode.NextActive -> (-actualBottomOffsetDp + rightOffsetXDp).dp
        }
    }

    fun handlePointerAt(localPosition: Offset, isDown: Boolean = false) {
        val coords = containerCoords ?: run {
            if (isDown) Log.d(TAG, "Down ignored: containerCoords is null")
            return
        }
        if (!coords.isAttached) {
            if (isDown) Log.d(TAG, "Down ignored: containerCoords is detached")
            return
        }

        val stableCoords = staticCoords?.takeIf { it.isAttached }
        val stablePosition = stableCoords?.localPositionOf(coords, localPosition) ?: localPosition
        val referenceSize = stableCoords?.size ?: coords.size
        val hitSlot = if (isVertical) {
            if (stablePosition.y < referenceSize.height / 2f) ButtonSlot.Start else ButtonSlot.End
        } else {
            if (stablePosition.x < referenceSize.width / 2f) ButtonSlot.Start else ButtonSlot.End
        }

        when (mode) {
            SliderMode.Static -> {
                lockedSlot = hitSlot
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                when (hitSlot) {
                    ButtonSlot.Start -> {
                        mode = SliderMode.PrevActive
                        if (currentInverted) currentOnNextPage() else currentOnPreviousPage()
                    }
                    ButtonSlot.End -> {
                        mode = SliderMode.NextActive
                        if (currentInverted) currentOnPreviousPage() else currentOnNextPage()
                    }
                }
            }
            SliderMode.PrevActive -> {
                if (hitSlot != lockedSlot) {
                    lockedSlot = hitSlot
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (currentInverted) currentOnNextPage() else currentOnPreviousPage()
                }
            }
            SliderMode.NextActive -> {
                if (hitSlot != lockedSlot) {
                    lockedSlot = hitSlot
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (currentInverted) currentOnPreviousPage() else currentOnNextPage()
                }
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        val gestureExclusionModifier = if (isVertical) Modifier.systemGestureExclusion() else Modifier
        val highlightBorderModifier = if (highlighted) {
            Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), CircleShape)
        } else {
            Modifier
        }
        val touchModifier = if (interactive) {
            Modifier.pointerInput(position) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentInteractive || currentPreviewState != SliderPreviewState.None) return@awaitEachGesture
                    down.consume()

                    try {
                        handlePointerAt(down.position, isDown = true)
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            event.changes.forEach { it.consume() }
                            if (change == null || !change.pressed) break

                            handlePointerAt(change.position)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        if (mode != SliderMode.Static) {
                            mode = SliderMode.Static
                        }
                        lockedSlot = null
                    }
                }
            }
        } else {
            Modifier
        }

        Box(modifier = modifier) {
            // Stable rest-position anchor so swipe offset animation doesn't shift hit-test coordinates.
            Box(
                modifier = Modifier
                    .offset(x = staticOffsetX, y = staticOffsetY)
                    .size(sliderWidthDp.dp, sliderHeightDp.dp)
                    .onGloballyPositioned { staticCoords = it },
            )

            if (showStaticGhost) {
                // Reference ghost anchored at the 0dp static position while previewing swipe offsets.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .offset(x = staticOffsetX, y = staticOffsetY)
                        .size(sliderWidthDp.dp, sliderHeightDp.dp)
                        .graphicsLayer { alpha = PREVIEW_GHOST_ALPHA }
                        .clip(CircleShape)
                        .background(baseCapsuleColor),
                ) {
                    SliderButtons(
                        isVertical = isVertical,
                        mode = SliderMode.Static,
                        lockedSlot = null,
                        primaryColor = basePrimaryColor,
                        centerDistance = centerDistance,
                        iconSizeDp = iconSizeDp,
                    )
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .offset(x = offsetX, y = offsetY)
                    .size(sliderWidthDp.dp, sliderHeightDp.dp)
                    .then(gestureExclusionModifier)
                    .clip(CircleShape)
                    .background(capsuleColor)
                    .then(highlightBorderModifier)
                    .onGloballyPositioned { containerCoords = it }
                    .then(touchModifier),
            ) {
                SliderButtons(
                    isVertical = isVertical,
                    mode = effectiveMode,
                    lockedSlot = effectiveLockedSlot,
                    primaryColor = primaryColor,
                    centerDistance = centerDistance,
                    iconSizeDp = iconSizeDp,
                )
            }
        }
    }
}

@Composable
private fun SliderButtons(
    isVertical: Boolean,
    mode: SliderMode,
    lockedSlot: ButtonSlot?,
    primaryColor: Color,
    centerDistance: Int,
    iconSizeDp: Int,
) {
    val startDirection = if (isVertical) TriangleDirection.Up else TriangleDirection.Left
    val endDirection = if (isVertical) TriangleDirection.Down else TriangleDirection.Right

    val centerOffset = (centerDistance / 2f).dp
    val startOffset = if (isVertical) Modifier.offset(y = -centerOffset) else Modifier.offset(x = -centerOffset)
    val endOffset = if (isVertical) Modifier.offset(y = centerOffset) else Modifier.offset(x = centerOffset)

    when (mode) {
        SliderMode.Static -> {
            TriangleButton(
                direction = startDirection,
                color = primaryColor,
                iconSizeDp = iconSizeDp,
                modifier = startOffset,
            )
            TriangleButton(
                direction = endDirection,
                color = primaryColor,
                iconSizeDp = iconSizeDp,
                modifier = endOffset,
            )
        }
        SliderMode.PrevActive, SliderMode.NextActive -> {
            val activeDirection = if (mode == SliderMode.PrevActive) startDirection else endDirection
            val lockedColor = primaryColor.copy(alpha = primaryColor.alpha * LOCKED_ALPHA)
            val startColor = if (lockedSlot == ButtonSlot.Start) lockedColor else primaryColor
            val endColor = if (lockedSlot == ButtonSlot.End) lockedColor else primaryColor
            TriangleButton(
                direction = activeDirection,
                color = startColor,
                iconSizeDp = iconSizeDp,
                modifier = startOffset,
            )
            TriangleButton(
                direction = activeDirection,
                color = endColor,
                iconSizeDp = iconSizeDp,
                modifier = endOffset,
            )
        }
    }
}

@Composable
fun SpringLoadedSliderHalfScreenGuide(
    position: SpringLoadedSliderPosition,
    text: String,
    modifier: Modifier = Modifier,
) {
    if (position == SpringLoadedSliderPosition.BOTTOM) return
    val alignment = if (position == SpringLoadedSliderPosition.LEFT) {
        Alignment.CenterStart
    } else {
        Alignment.CenterEnd
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier = modifier.fillMaxSize()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(alignment)
                    .fillMaxWidth(0.5f)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                    ),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
                ) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SpringLoadedSliderDragOverlay(
    position: SpringLoadedSliderPosition,
    doneText: String,
    bottomHintText: String,
    onDragDeltaDp: (dxDp: Float, dyDp: Float) -> Unit,
    onDragFinished: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val currentOnDragDeltaDp by rememberUpdatedState(onDragDeltaDp)
    val currentOnDragFinished by rememberUpdatedState(onDragFinished)

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(position) {
                detectDragGestures(
                    onDragEnd = { currentOnDragFinished() },
                    onDragCancel = { currentOnDragFinished() },
                ) { change, dragAmount ->
                    change.consume()
                    val dxDp = with(density) { dragAmount.x.toDp().value }
                    val dyDp = with(density) { dragAmount.y.toDp().value }
                    currentOnDragDeltaDp(dxDp, dyDp)
                }
            },
    ) {
        if (position == SpringLoadedSliderPosition.BOTTOM) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 16.dp),
            ) {
                Text(
                    text = bottomHintText,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }

        Button(
            onClick = onDone,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = 16.dp),
        ) {
            Text(text = doneText)
        }
    }
}

@Composable
private fun TriangleButton(
    direction: TriangleDirection,
    color: Color,
    iconSizeDp: Int,
    modifier: Modifier = Modifier,
) {
    val rotation = when (direction) {
        TriangleDirection.Right -> 0f
        TriangleDirection.Down -> 90f
        TriangleDirection.Left -> 180f
        TriangleDirection.Up -> -90f
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(iconSizeDp.dp),
    ) {
        Icon(
            // KMK -->
            imageVector = Icons.Rounded.PlayArrow,
            // KMK <--
            contentDescription = null,
            tint = color,
            modifier = Modifier
                .size(iconSizeDp.dp)
                .rotate(rotation),
        )
    }
}

@PreviewLightDark
@Composable
private fun SpringLoadedPageSliderPreview() {
    TachiyomiPreviewTheme {
        Surface {
            SpringLoadedPageSlider(
                onPreviousPage = {},
                onNextPage = {},
                modifier = Modifier.padding(top = 80.dp, bottom = 16.dp, start = 16.dp, end = 16.dp),
            )
        }
    }
}
