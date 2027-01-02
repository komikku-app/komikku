package eu.kanade.tachiyomi.ui.reader.setting

import android.os.Build
import androidx.compose.ui.graphics.BlendMode
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerConfig
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR

class ReaderPreferences(
    // KMK -->
    private val preferenceStore: PreferenceStore,
    // KMK <--
) {

    // region General

    // SY -->
    val pageTransitionsPager: Preference<Boolean> = preferenceStore.getBoolean("pref_enable_transitions_pager_key", true)

    val pageTransitionsWebtoon: Preference<Boolean> = preferenceStore.getBoolean("pref_enable_transitions_webtoon_key", true)
    // SY <--

    val flashOnPageChange: Preference<Boolean> = preferenceStore.getBoolean("pref_reader_flash", false)

    val flashDurationMillis: Preference<Int> = preferenceStore.getInt("pref_reader_flash_duration", MILLI_CONVERSION)

    val flashPageInterval: Preference<Int> = preferenceStore.getInt("pref_reader_flash_interval", 1)

    val flashColor: Preference<FlashColor> = preferenceStore.getEnum("pref_reader_flash_mode", FlashColor.BLACK)

    val doubleTapAnimSpeed: Preference<Int> = preferenceStore.getInt("pref_double_tap_anim_speed", 500)

    val showPageNumber: Preference<Boolean> = preferenceStore.getBoolean("pref_show_page_number_key", true)

    val showReadingMode: Preference<Boolean> = preferenceStore.getBoolean("pref_show_reading_mode", true)

    val fullscreen: Preference<Boolean> = preferenceStore.getBoolean("fullscreen", true)

    val drawUnderCutout: Preference<Boolean> = preferenceStore.getBoolean("cutout_short", true)

    val keepScreenOn: Preference<Boolean> = preferenceStore.getBoolean("pref_keep_screen_on_key", false)

    val defaultReadingMode: Preference<Int> = preferenceStore.getInt(
        "pref_default_reading_mode_key",
        ReadingMode.RIGHT_TO_LEFT.flagValue,
    )

    val defaultOrientationType: Preference<Int> = preferenceStore.getInt(
        "pref_default_orientation_type_key",
        ReaderOrientation.FREE.flagValue,
    )

    val webtoonDoubleTapZoomEnabled: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_enable_double_tap_zoom_webtoon",
        true,
    )

    // KMK -->
    val pagedDoubleTapZoomEnabled: Preference<Boolean> = preferenceStore.getBoolean("pref_enable_double_tap_zoom_paged", true)

    val webtoonPinchToZoomEnabled: Preference<Boolean> = preferenceStore.getBoolean("pref_enable_pinch_to_zoom_webtoon", true)
    // KMK <--

    val imageScaleType: Preference<Int> = preferenceStore.getInt("pref_image_scale_type_key", 1)

    // KMK -->
    val webtoonScaleType: Preference<WebtoonScaleType> = preferenceStore.getEnum("pref_webtoon_scale_type_key", WebtoonScaleType.FIT)
    val longStripGapSmartScale: Preference<Boolean> = preferenceStore.getBoolean("pref_webtoon_smart_scale_long_strip_gap", false)
    // KMK <--

    val zoomStart: Preference<Int> = preferenceStore.getInt("pref_zoom_start_key", 1)

    val readerTheme: Preference<Int> = preferenceStore.getInt("pref_reader_theme_key", 1)

    val alwaysShowChapterTransition: Preference<Boolean> = preferenceStore.getBoolean(
        "always_show_chapter_transition",
        true,
    )

    val cropBorders: Preference<Boolean> = preferenceStore.getBoolean("crop_borders", false)

    val navigateToPan: Preference<Boolean> = preferenceStore.getBoolean("navigate_pan", true)

    val landscapeZoom: Preference<Boolean> = preferenceStore.getBoolean("landscape_zoom", true)

    // KMK -->
    val landscapeZoomType: Preference<LandscapeZoomScaleType> = preferenceStore.getEnum("landscape_zoom_type", LandscapeZoomScaleType.FIT)
    // KMK <--

    val cropBordersWebtoon: Preference<Boolean> = preferenceStore.getBoolean("crop_borders_webtoon", false)

    val webtoonSidePadding: Preference<Int> = preferenceStore.getInt("webtoon_side_padding", WEBTOON_PADDING_MIN)

    val readerHideThreshold: Preference<ReaderHideThreshold> = preferenceStore.getEnum(
        "reader_hide_threshold",
        ReaderHideThreshold.LOW,
    )

    val folderPerManga: Preference<Boolean> = preferenceStore.getBoolean("create_folder_per_manga", false)

    val skipRead: Preference<Boolean> = preferenceStore.getBoolean("skip_read", false)

    val skipFiltered: Preference<Boolean> = preferenceStore.getBoolean("skip_filtered", true)

    val skipDupe: Preference<Boolean> = preferenceStore.getBoolean("skip_dupe", false)

    val webtoonDisableZoomOut: Preference<Boolean> = preferenceStore.getBoolean("webtoon_disable_zoom_out", false)

    // KMK -->
    val pagedDisableZoomIn: Preference<Boolean> = preferenceStore.getBoolean("paged_disable_zoom_in", false)
    // KMK <--

    // endregion

    // region Split two-page spread

    val dualPageSplitPaged: Preference<Boolean> = preferenceStore.getBoolean("pref_dual_page_split", false)

    val dualPageInvertPaged: Preference<Boolean> = preferenceStore.getBoolean("pref_dual_page_invert", false)

    val dualPageSplitWebtoon: Preference<Boolean> = preferenceStore.getBoolean("pref_dual_page_split_webtoon", false)

    val dualPageInvertWebtoon: Preference<Boolean> = preferenceStore.getBoolean("pref_dual_page_invert_webtoon", false)

    val dualPageRotateToFit: Preference<Boolean> = preferenceStore.getBoolean("pref_dual_page_rotate", false)

    val dualPageRotateToFitInvert: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_dual_page_rotate_invert",
        false,
    )

    val dualPageRotateToFitWebtoon: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_dual_page_rotate_webtoon",
        false,
    )

    val dualPageRotateToFitInvertWebtoon: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_dual_page_rotate_invert_webtoon",
        false,
    )

    // endregion

    // region Color filter

    val customBrightness: Preference<Boolean> = preferenceStore.getBoolean("pref_custom_brightness_key", false)

    val customBrightnessValue: Preference<Int> = preferenceStore.getInt("custom_brightness_value", 0)

    val colorFilter: Preference<Boolean> = preferenceStore.getBoolean("pref_color_filter_key", false)

    val colorFilterValue: Preference<Int> = preferenceStore.getInt("color_filter_value", 0)

    val colorFilterMode: Preference<Int> = preferenceStore.getInt("color_filter_mode", 0)

    val grayscale: Preference<Boolean> = preferenceStore.getBoolean("pref_grayscale", false)

    val invertedColors: Preference<Boolean> = preferenceStore.getBoolean("pref_inverted_colors", false)

    // endregion

    // region Controls

    val readWithLongTap: Preference<Boolean> = preferenceStore.getBoolean("reader_long_tap", true)

    val readWithVolumeKeys: Preference<Boolean> = preferenceStore.getBoolean("reader_volume_keys", false)

    val readWithVolumeKeysInverted: Preference<Boolean> = preferenceStore.getBoolean(
        "reader_volume_keys_inverted",
        false,
    )

    val navigationModePager: Preference<Int> = preferenceStore.getInt("reader_navigation_mode_pager", 0)

    val navigationModeWebtoon: Preference<Int> = preferenceStore.getInt("reader_navigation_mode_webtoon", 0)

    val pagerNavInverted: Preference<TappingInvertMode> = preferenceStore.getEnum(
        "reader_tapping_inverted",
        TappingInvertMode.NONE,
    )

    val webtoonNavInverted: Preference<TappingInvertMode> = preferenceStore.getEnum(
        "reader_tapping_inverted_webtoon",
        TappingInvertMode.NONE,
    )

    val showNavigationOverlayNewUser: Preference<Boolean> = preferenceStore.getBoolean(
        "reader_navigation_overlay_new_user",
        true,
    )

    val showNavigationOverlayOnStart: Preference<Boolean> = preferenceStore.getBoolean(
        "reader_navigation_overlay_on_start",
        false,
    )

    // KMK -->
    val smallerTapZone: Preference<Boolean> = preferenceStore.getBoolean("reader_navigation_smaller_tap_zone", false)

    val springLoadedSlider: Preference<Boolean> = preferenceStore.getBoolean("pref_reader_spring_loaded_slider", false)

    val springLoadedSliderPosition: Preference<SpringLoadedSliderPosition> = preferenceStore.getEnum(
        "pref_reader_spring_loaded_slider_position",
        SpringLoadedSliderPosition.BOTTOM,
    )

    val springLoadedSliderSyncVertical: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_reader_spring_loaded_slider_sync_vertical",
        false,
    )

    val springLoadedSliderInvertMode: Preference<SpringLoadedSliderInvertMode> = preferenceStore.getEnum(
        "pref_reader_spring_loaded_slider_invert_mode",
        SpringLoadedSliderInvertMode.AUTO,
    )

    val springLoadedSliderSize: Preference<SpringLoadedSliderSize> = preferenceStore.getEnum(
        "pref_reader_spring_loaded_slider_size",
        SpringLoadedSliderSize.MEDIUM,
    )

    val springLoadedSliderOpacity: Preference<Int> = preferenceStore.getInt(
        "pref_reader_spring_loaded_slider_opacity",
        100,
    )

    private val springLoadedSliderActivePresetMap: Map<SpringLoadedSliderPosition, Preference<Int>> =
        SpringLoadedSliderPosition.entries.associateWith { position ->
            preferenceStore.getInt("pref_reader_spring_loaded_slider_active_preset_${position.name.lowercase()}", 0)
        }

    fun springLoadedSliderActivePreset(position: SpringLoadedSliderPosition): Preference<Int> =
        springLoadedSliderActivePresetMap.getValue(position)

    private val springLoadedSliderPrefsMap:
        Map<Triple<SpringLoadedSliderPosition, Boolean, Int>, SpringLoadedSliderModePrefs> =
        buildMap {
            SpringLoadedSliderPosition.entries.forEach { position ->
                listOf(false, true).forEach { isLandscape ->
                    for (presetIndex in 0..2) {
                        put(
                            Triple(position, isLandscape, presetIndex),
                            SpringLoadedSliderModePrefs(preferenceStore, position, isLandscape, presetIndex),
                        )
                    }
                }
            }
        }

    private val sliderSyncLock = Any()

    fun springLoadedSliderPrefs(
        position: SpringLoadedSliderPosition,
        isLandscape: Boolean,
        presetIndex: Int = 0,
    ): SpringLoadedSliderModePrefs {
        return springLoadedSliderPrefsMap.getValue(
            Triple(position, isLandscape, presetIndex.coerceIn(0, 2)),
        )
    }

    fun setSpringLoadedSliderParam(
        position: SpringLoadedSliderPosition,
        isLandscape: Boolean,
        presetIndex: Int = 0,
        setter: SpringLoadedSliderModePrefs.() -> Unit,
    ) {
        val safePresetIndex = presetIndex.coerceIn(0, 2)
        synchronized(sliderSyncLock) {
            val recorded = mutableMapOf<String, Int>()
            val recordingPrefs = SpringLoadedSliderModePrefs(
                preferenceStore = RecordingIntPreferenceStore(preferenceStore, recorded),
                position = position,
                isLandscape = isLandscape,
                presetIndex = safePresetIndex,
                migrateLegacy = false,
            )
            recordingPrefs.setter()
            if (recorded.isEmpty()) return

            val source = springLoadedSliderPrefs(position, isLandscape, safePresetIndex)
            if (springLoadedSliderSyncVertical.get() && position != SpringLoadedSliderPosition.BOTTOM) {
                val left = springLoadedSliderPrefs(SpringLoadedSliderPosition.LEFT, isLandscape, safePresetIndex)
                val right = springLoadedSliderPrefs(SpringLoadedSliderPosition.RIGHT, isLandscape, safePresetIndex)
                val updates = buildMap {
                    recorded.forEach { (key, value) ->
                        when (key) {
                            source.bottomOffset.key() -> {
                                put(left.bottomOffset.key(), value)
                                put(right.bottomOffset.key(), value)
                            }
                            source.sideOffset.key() -> {
                                put(left.sideOffset.key(), value)
                                put(right.sideOffset.key(), value)
                            }
                            source.leftOffsetX.key() -> {
                                put(left.leftOffsetX.key(), value)
                                put(right.leftOffsetX.key(), value)
                            }
                            source.rightOffsetX.key() -> {
                                put(left.rightOffsetX.key(), value)
                                put(right.rightOffsetX.key(), value)
                            }
                            source.buttonSpacing.key() -> {
                                put(left.buttonSpacing.key(), value)
                                put(right.buttonSpacing.key(), value)
                            }
                            else -> put(key, value)
                        }
                    }
                }
                preferenceStore.putInts(updates)
            } else {
                preferenceStore.putInts(recorded)
            }
        }
    }

    fun syncVerticalSpringLoadedSliderParams(
        sourcePosition: SpringLoadedSliderPosition,
        isLandscape: Boolean,
        presetIndex: Int = 0,
    ) {
        if (sourcePosition == SpringLoadedSliderPosition.BOTTOM) return
        val safePresetIndex = presetIndex.coerceIn(0, 2)
        synchronized(sliderSyncLock) {
            val source = springLoadedSliderPrefs(sourcePosition, isLandscape, safePresetIndex)
            val targetPosition = if (sourcePosition == SpringLoadedSliderPosition.LEFT) {
                SpringLoadedSliderPosition.RIGHT
            } else {
                SpringLoadedSliderPosition.LEFT
            }
            val target = springLoadedSliderPrefs(targetPosition, isLandscape, safePresetIndex)
            preferenceStore.putInts(
                mapOf(
                    target.bottomOffset.key() to source.bottomOffset.get(),
                    target.sideOffset.key() to source.sideOffset.get(),
                    target.leftOffsetX.key() to source.leftOffsetX.get(),
                    target.rightOffsetX.key() to source.rightOffsetX.get(),
                    target.buttonSpacing.key() to source.buttonSpacing.get(),
                ),
            )
        }
    }
    // KMK <--

    // endregion

    // SY -->

    val readerThreads: Preference<Int> = preferenceStore.getInt("eh_reader_threads", 2)

    val readerInstantRetry: Preference<Boolean> = preferenceStore.getBoolean("eh_reader_instant_retry", true)

    val aggressivePageLoading: Preference<Boolean> = preferenceStore.getBoolean("eh_aggressive_page_loading", false)

    val cacheSize: Preference<String> = preferenceStore.getString("eh_cache_size", "75")

    val autoscrollInterval: Preference<Float> = preferenceStore.getFloat("eh_util_autoscroll_interval", 3f)

    val smoothAutoScroll: Preference<Boolean> = preferenceStore.getBoolean("smooth_auto_scroll", true)

    val preserveReadingPosition: Preference<Boolean> = preferenceStore.getBoolean("eh_preserve_reading_position", false)

    val preloadSize: Preference<Int> = preferenceStore.getInt("eh_preload_size", 10)

    val useAutoWebtoon: Preference<Boolean> = preferenceStore.getBoolean("eh_use_auto_webtoon", true)

    val continuousVerticalTappingByPage: Preference<Boolean> = preferenceStore.getBoolean("continuous_vertical_tapping_by_page", false)

    val cropBordersContinuousVertical: Preference<Boolean> = preferenceStore.getBoolean("crop_borders_continues_vertical", false)

    val forceHorizontalSeekbar: Preference<Boolean> = preferenceStore.getBoolean("pref_force_horz_seekbar", false)

    val landscapeVerticalSeekbar: Preference<Boolean> = preferenceStore.getBoolean("pref_show_vert_seekbar_landscape", false)

    val leftVerticalSeekbar: Preference<Boolean> = preferenceStore.getBoolean("pref_left_handed_vertical_seekbar", false)

    val readerBottomButtons: Preference<Set<String>> = preferenceStore.getStringSet("reader_bottom_buttons", ReaderBottomButton.BUTTONS_DEFAULTS)

    val pageLayout: Preference<Int> = preferenceStore.getInt("page_layout", PagerConfig.PageLayout.AUTOMATIC)

    val invertDoublePages: Preference<Boolean> = preferenceStore.getBoolean("invert_double_pages", false)

    val centerMarginType: Preference<Int> = preferenceStore.getInt("center_margin_type", PagerConfig.CenterMarginType.NONE)

    val archiveReaderMode: Preference<Int> = preferenceStore.getInt("archive_reader_mode", ArchiveReaderMode.LOAD_FROM_FILE)
    // SY <--

    enum class FlashColor {
        BLACK,
        WHITE,
        WHITE_BLACK,
    }

    enum class TappingInvertMode(
        val titleRes: StringResource,
        val shouldInvertHorizontal: Boolean = false,
        val shouldInvertVertical: Boolean = false,
    ) {
        NONE(MR.strings.tapping_inverted_none),
        HORIZONTAL(MR.strings.tapping_inverted_horizontal, shouldInvertHorizontal = true),
        VERTICAL(MR.strings.tapping_inverted_vertical, shouldInvertVertical = true),
        BOTH(MR.strings.tapping_inverted_both, shouldInvertHorizontal = true, shouldInvertVertical = true),
    }

    enum class ReaderHideThreshold(val threshold: Int) {
        HIGHEST(5),
        HIGH(13),
        LOW(31),
        LOWEST(47),
    }

    // KMK -->
    enum class LandscapeZoomScaleType(
        val titleRes: StringResource,
    ) {
        FIT(MR.strings.scale_type_fit_screen),
        DOUBLE(KMR.strings.scale_type_double),
    }

    enum class WebtoonScaleType(
        val titleRes: StringResource,
        val ratio: Float,
    ) {
        FIT(MR.strings.scale_type_fit_screen, 0f),
        R4_3(KMR.strings.scale_type_4_3, 3f / 4f),
        R3_2(KMR.strings.scale_type_3_2, 2f / 3f),
        R16_9(KMR.strings.scale_type_16_9, 9f / 16f),
        R20_9(KMR.strings.scale_type_20_9, 9f / 20f),
    }

    enum class SpringLoadedSliderInvertMode(val titleRes: StringResource) {
        AUTO(KMR.strings.pref_spring_loaded_slider_invert_auto),
        OFF(KMR.strings.pref_spring_loaded_slider_invert_off),
        ON(KMR.strings.pref_spring_loaded_slider_invert_on),
    }

    enum class SpringLoadedSliderSize(val titleRes: StringResource, val buttonSizeDp: Int, val iconSizeDp: Int) {
        SMALL(KMR.strings.pref_spring_loaded_slider_size_small, 36, 18),
        MEDIUM(KMR.strings.pref_spring_loaded_slider_size_medium, 44, 22),
        LARGE(KMR.strings.pref_spring_loaded_slider_size_large, 52, 26),
    }

    enum class SpringLoadedSliderPosition(
        val titleRes: StringResource,
        val settingsTitleRes: StringResource,
    ) {
        BOTTOM(
            KMR.strings.pref_spring_loaded_slider_position_bottom,
            KMR.strings.pref_spring_loaded_slider_settings_bottom,
        ),
        LEFT(
            KMR.strings.pref_spring_loaded_slider_position_left,
            KMR.strings.pref_spring_loaded_slider_settings_left,
        ),
        RIGHT(
            KMR.strings.pref_spring_loaded_slider_position_right,
            KMR.strings.pref_spring_loaded_slider_settings_right,
        ),
        ;

        fun effectiveFor(isWebtoonMode: Boolean): SpringLoadedSliderPosition =
            if (isWebtoonMode && this == BOTTOM) RIGHT else this
    }

    class SpringLoadedSliderModePrefs(
        preferenceStore: PreferenceStore,
        position: SpringLoadedSliderPosition,
        isLandscape: Boolean,
        presetIndex: Int = 0,
        migrateLegacy: Boolean = true,
    ) {
        private val orientationKey = if (isLandscape) "landscape" else "portrait"
        private val presetSuffix = if (presetIndex == 0) "" else "_p$presetIndex"
        private val posName = position.name.lowercase()
        private val keyPrefix = "pref_reader_spring_loaded_slider_percent_${orientationKey}_$posName$presetSuffix"
        private val baseKeyPrefix = "pref_reader_spring_loaded_slider_${orientationKey}_$posName$presetSuffix"

        val defaultBottomOffset: Int = when {
            position == SpringLoadedSliderPosition.BOTTOM -> 10
            isLandscape -> 40
            else -> 20
        }

        val defaultSideOffset: Int = when {
            position == SpringLoadedSliderPosition.BOTTOM -> 50
            isLandscape -> 15
            else -> 50
        }

        val bottomOffset: Preference<Int> = preferenceStore.getInt(
            "${keyPrefix}_bottom_offset",
            defaultBottomOffset,
        )

        val sideOffset: Preference<Int> = preferenceStore.getInt(
            "${keyPrefix}_side_offset",
            defaultSideOffset,
        )

        init {
            if (migrateLegacy) {
                val legacyBottomOffset = preferenceStore.getInt("${baseKeyPrefix}_bottom_offset", 0)
                if (legacyBottomOffset.isSet()) {
                    if (!bottomOffset.isSet()) {
                        bottomOffset.set(legacyBottomOffset.get().coerceIn(0, 100))
                    }
                    legacyBottomOffset.delete()
                }

                val legacySideOffset = preferenceStore.getInt("${baseKeyPrefix}_side_offset", 0)
                if (legacySideOffset.isSet()) {
                    if (!sideOffset.isSet()) {
                        sideOffset.set(legacySideOffset.get().coerceIn(0, 100))
                    }
                    legacySideOffset.delete()
                }
            }
        }

        val leftOffsetX: Preference<Int> = preferenceStore.getInt(
            "${baseKeyPrefix}_left_offset_x",
            SLIDER_LEFT_OFFSET_X_DEFAULT,
        )

        val rightOffsetX: Preference<Int> = preferenceStore.getInt(
            "${baseKeyPrefix}_right_offset_x",
            SLIDER_RIGHT_OFFSET_X_DEFAULT,
        )

        val buttonSpacing: Preference<Int> = preferenceStore.getInt(
            "${baseKeyPrefix}_button_spacing",
            SLIDER_BUTTON_SPACING_DEFAULT,
        )
    }

    private class RecordingIntPreferenceStore(
        private val delegate: PreferenceStore,
        private val recorded: MutableMap<String, Int>,
    ) : PreferenceStore by delegate {
        override fun getInt(key: String, defaultValue: Int): Preference<Int> {
            val real = delegate.getInt(key, defaultValue)
            return object : Preference<Int> by real {
                override fun get(): Int = recorded[key] ?: real.get()

                override fun set(value: Int) {
                    recorded[key] = value
                }

                override fun isSet(): Boolean = key in recorded || real.isSet()
            }
        }
    }
    // KMK <--

    object ArchiveReaderMode {
        const val LOAD_FROM_FILE = 0
        const val LOAD_INTO_MEMORY = 1
        const val CACHE_TO_DISK = 2
    }

    companion object {
        const val WEBTOON_PADDING_MIN = 0
        const val WEBTOON_PADDING_MAX = 25

        // KMK -->
        const val SLIDER_LEFT_OFFSET_X_DEFAULT = -10
        const val SLIDER_RIGHT_OFFSET_X_DEFAULT = 10
        const val SLIDER_BUTTON_SPACING_DEFAULT = 16
        val SLIDER_BUTTON_SPACING_RANGE = -36..120
        // KMK <--

        const val MILLI_CONVERSION = 100

        val TapZones = listOf(
            MR.strings.label_default,
            MR.strings.l_nav,
            MR.strings.kindlish_nav,
            MR.strings.edge_nav,
            MR.strings.right_and_left_nav,
            MR.strings.disabled_nav,
        )

        val ImageScaleType = listOf(
            MR.strings.scale_type_fit_screen,
            MR.strings.scale_type_stretch,
            MR.strings.scale_type_fit_width,
            MR.strings.scale_type_fit_height,
            MR.strings.scale_type_original_size,
            MR.strings.scale_type_smart_fit,
        )

        val ZoomStart = listOf(
            MR.strings.zoom_start_automatic,
            MR.strings.zoom_start_left,
            MR.strings.zoom_start_right,
            MR.strings.zoom_start_center,
        )

        // KMK -->
        val zoomWideImagesAllowedList = listOf(
            SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE,
            SubsamplingScaleImageView.SCALE_TYPE_ORIGINAL_SIZE,
        )
        // KMK <--

        val ColorFilterMode = buildList {
            addAll(
                listOf(
                    MR.strings.label_default to BlendMode.SrcOver,
                    MR.strings.filter_mode_multiply to BlendMode.Modulate,
                    MR.strings.filter_mode_screen to BlendMode.Screen,
                ),
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                addAll(
                    listOf(
                        MR.strings.filter_mode_overlay to BlendMode.Overlay,
                        MR.strings.filter_mode_lighten to BlendMode.Lighten,
                        MR.strings.filter_mode_darken to BlendMode.Darken,
                    ),
                )
            }
        }

        // SY -->
        val PageLayouts = listOf(
            SYMR.strings.single_page,
            SYMR.strings.double_pages,
            SYMR.strings.automatic_orientation,
        )

        val CenterMarginTypes = listOf(
            SYMR.strings.center_margin_none,
            SYMR.strings.center_margin_double_page,
            SYMR.strings.center_margin_wide_page,
            SYMR.strings.center_margin_double_and_wide_page,
        )

        val archiveModeTypes = listOf(
            SYMR.strings.archive_mode_load_from_file,
            SYMR.strings.archive_mode_load_into_memory,
            SYMR.strings.archive_mode_cache_to_disk,
        )
        // SY <--
    }
}
