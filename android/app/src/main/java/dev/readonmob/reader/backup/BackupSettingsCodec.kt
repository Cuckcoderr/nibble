package dev.readonmob.reader.backup

import android.content.Context
import android.content.SharedPreferences
import dev.readonmob.reader.LibraryViewPreference
import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppearanceKeys
import dev.readonmob.reader.appearance.AppearancePreferences
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.accessibleLabelRes
import dev.readonmob.reader.appearance.labelRes
import dev.readonmob.reader.text.ReadingCreditTracker
import dev.readonmob.reader.text.ReadingPace
import dev.readonmob.reader.text.TextAlignment
import org.json.JSONObject

/**
 * Portable, privacy-safe settings snapshot carried in backup manifests and restore journals.
 * Stores only explicitly present recognized settings keys so absent fields preserve target defaults.
 */
internal data class BackupSettings(
    val appearanceEntries: Map<String, Any> = emptyMap(),
    val libraryGridView: Boolean? = null,
    val observedWpm: Double? = null,
) {
    val isEmpty: Boolean
        get() = appearanceEntries.isEmpty() && libraryGridView == null && observedWpm == null

    val hasAppearanceSettings: Boolean
        get() = appearanceEntries.isNotEmpty()

    val legacyDark: Boolean?
        get() = appearanceEntries[AppearanceKeys.DARK] as? Boolean

    companion object {
        val EMPTY = BackupSettings()

        fun fromLegacyDark(dark: Boolean?): BackupSettings =
            if (dark == null) EMPTY else BackupSettings(appearanceEntries = mapOf(AppearanceKeys.DARK to dark))
    }
}

internal object BackupSettingsCodec {
    private const val MAX_OPTION_ID_LENGTH = 128

    fun exportFromPreferences(preferences: SharedPreferences): BackupSettings {
        val exportedAppearance = AppearancePreferences.exportToJson(preferences)
        val entries = LinkedHashMap<String, Any>()
        for (key in AppearanceKeys.ALL) {
            val value = exportedAppearance.opt(key)
            if (value != null && value !== JSONObject.NULL) {
                normalizeAppearanceValue(key, value)?.let { entries[key] = it }
            }
        }
        val pace = if (preferences.contains(ReadingPace.KEY)) validPace(ReadingPace.saved(preferences)) else null
        return BackupSettings(
            appearanceEntries = entries,
            libraryGridView = LibraryViewPreference.isGridView(preferences),
            observedWpm = pace,
        )
    }

    fun toJson(settings: BackupSettings): JSONObject = JSONObject().apply {
        settings.appearanceEntries.forEach { (key, value) -> put(key, value) }
        settings.libraryGridView?.let { put(LibraryViewPreference.KEY_LIBRARY_GRID_VIEW, it) }
        settings.observedWpm?.let(::validPace)?.let { put(ReadingPace.KEY, it) }
    }

    fun fromJson(settingsObj: JSONObject?): BackupSettings {
        if (settingsObj == null) return BackupSettings.EMPTY
        val entries = LinkedHashMap<String, Any>()
        for (key in AppearanceKeys.ALL) {
            if (settingsObj.isNull(key)) continue
            val raw = settingsObj.opt(key)
            normalizeAppearanceValue(key, raw)?.let { entries[key] = it }
        }
        val gridView = settingsObj.opt(LibraryViewPreference.KEY_LIBRARY_GRID_VIEW) as? Boolean
        val pace = (settingsObj.opt(ReadingPace.KEY) as? Number)?.toDouble()?.let(::validPace)
        return BackupSettings(appearanceEntries = entries, libraryGridView = gridView, observedWpm = pace)
    }

    fun resolveAppearance(
        settings: BackupSettings,
        current: AppearanceStyle,
    ): AppearanceStyle? {
        if (!settings.hasAppearanceSettings) return null
        val json = JSONObject().apply {
            settings.appearanceEntries.forEach { (key, value) -> put(key, value) }
        }
        return AppearancePreferences.importFromJson(json, fallback = current)
    }

    fun applyToPreferences(
        preferences: SharedPreferences,
        settings: BackupSettings,
        appearanceLock: Any,
        isRecovery: Boolean,
        shouldApplyRecoveredAppearance: () -> Boolean,
        onAppearanceApplied: (AppearanceStyle) -> Unit,
        onLibraryGridViewApplied: (Boolean) -> Unit,
    ) {
        if (settings.hasAppearanceSettings) {
            synchronized(appearanceLock) {
                if (!isRecovery || shouldApplyRecoveredAppearance()) {
                    val resolved = resolveAppearance(settings, AppearancePreferences.read(preferences))
                    if (resolved != null) {
                        AppearancePreferences.applyImported(
                            preferences = preferences,
                            imported = resolved,
                            synchronous = true,
                            onApplied = onAppearanceApplied,
                        )
                    }
                }
            }
        }
        settings.libraryGridView?.let { gridView ->
            preferences.edit().putBoolean(LibraryViewPreference.KEY_LIBRARY_GRID_VIEW, gridView).commit()
            onLibraryGridViewApplied(gridView)
        }
        settings.observedWpm?.let(::validPace)?.let { pace ->
            if (!preferences.contains(ReadingPace.KEY)) {
                preferences.edit().putFloat(ReadingPace.KEY, pace.toFloat()).commit()
            }
        }
    }

    fun buildPreviewChanges(
        context: Context,
        preferences: SharedPreferences,
        settings: BackupSettings,
    ): List<String> {
        val now = AppearancePreferences.read(preferences)
        val then = resolveAppearance(settings, now) ?: now
        val changes = ArrayList<String>()
        fun <T> compare(label: Int, value: (AppearanceStyle) -> T, words: (AppearanceStyle) -> String) {
            if (value(now) != value(then)) changes += formatChange(context, label, words(now), words(then))
        }
        compare(R.string.wheel_color, { it.theme to it.preservedThemeId }) {
            optionLabel(context, it.theme.labelRes(), it.preservedThemeId)
        }
        compare(R.string.wheel_font, { it.font to it.preservedFontId }) {
            optionLabel(context, it.font.accessibleLabelRes(), it.preservedFontId)
        }
        compare(R.string.restore_preview_setting_font_size, { it.fontSizeSp }) {
            context.getString(R.string.restore_preview_setting_sp_value, it.fontSizeSp)
        }
        compare(R.string.wheel_lines, { it.lineHeight to it.preservedLineHeightId }) {
            optionLabel(context, it.lineHeight.labelRes(), it.preservedLineHeightId)
        }
        compare(R.string.appearance_margins, { it.margin to it.preservedMarginId }) {
            optionLabel(context, it.margin.labelRes(), it.preservedMarginId)
        }
        compare(R.string.restore_preview_setting_words_per_slide, { it.wordLimit }) { it.wordLimit.toString() }
        compare(R.string.wheel_align, { it.alignment }) { alignmentLabel(context, it.alignment) }
        compare(R.string.restore_preview_setting_navigation, { it.leftHanded }) { handednessLabel(context, it.leftHanded) }
        val currentGrid = LibraryViewPreference.isGridView(preferences)
        val targetGrid = settings.libraryGridView ?: currentGrid
        if (currentGrid != targetGrid) {
            changes += formatChange(
                context,
                R.string.restore_preview_setting_library_layout,
                libraryLayoutLabel(context, currentGrid),
                libraryLayoutLabel(context, targetGrid),
            )
        }
        return changes
    }

    private fun validPace(value: Double): Double? =
        value.takeIf { it.isFinite() && it in ReadingCreditTracker.MIN_WPM..ReadingCreditTracker.MAX_WPM }

    private fun normalizeAppearanceValue(key: String, raw: Any?): Any? = when (key) {
        AppearanceKeys.DARK, AppearanceKeys.LEFT_HANDED -> raw as? Boolean
        AppearanceKeys.FONT_SIZE, AppearanceKeys.WORD_LIMIT -> when (raw) {
            is Int -> raw
            is Long -> raw.toInt()
            is Double -> raw.toInt()
            is Float -> raw.toInt()
            else -> null
        }
        AppearanceKeys.THEME, AppearanceKeys.FONT, AppearanceKeys.ALIGNMENT ->
            (raw as? String)?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_OPTION_ID_LENGTH }
        AppearanceKeys.LINE_HEIGHT, AppearanceKeys.MARGIN -> when (raw) {
            is String -> raw.trim().takeIf { it.isNotEmpty() && it.length <= MAX_OPTION_ID_LENGTH }
            is Int, is Long, is Double, is Float -> raw
            else -> null
        }
        else -> null
    }

    private fun formatChange(context: Context, labelRes: Int, from: String, to: String): String =
        context.getString(R.string.restore_preview_setting_change, context.getString(labelRes), from, to)

    private fun optionLabel(context: Context, labelRes: Int, preservedId: String?): String {
        val label = context.getString(labelRes)
        return if (preservedId == null) label else context.getString(R.string.restore_preview_setting_preserved_option, preservedId, label)
    }

    private fun alignmentLabel(context: Context, alignment: TextAlignment): String = context.getString(
        when (alignment) {
            TextAlignment.LEFT -> R.string.reader_align_left
            TextAlignment.RIGHT -> R.string.reader_align_right
            TextAlignment.JUSTIFY -> R.string.reader_align_justify
        },
    )

    private fun handednessLabel(context: Context, leftHanded: Boolean): String = context.getString(
        if (leftHanded) R.string.restore_preview_setting_left_handed else R.string.restore_preview_setting_right_handed,
    )

    private fun libraryLayoutLabel(context: Context, gridView: Boolean): String = context.getString(
        if (gridView) R.string.restore_preview_setting_layout_grid else R.string.restore_preview_setting_layout_list,
    )
}
