package dev.readonmob.reader.appearance

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal object AppearancePreferences {
    fun read(preferences: SharedPreferences): AppearanceStyle =
        AppearanceBackupCodec.fromMap(preferences.all) ?: AppearanceStyle()

    fun write(
        preferences: SharedPreferences,
        style: AppearanceStyle,
        synchronous: Boolean = false,
    ) {
        val clean = style.sanitized()
        val editor = preferences.edit()
            .putBoolean(AppearanceKeys.DARK, clean.dark)
            .putString(AppearanceKeys.THEME, clean.effectiveThemeId)
            .putString(AppearanceKeys.FONT, clean.effectiveFontId)
            .putInt(AppearanceKeys.FONT_SIZE, clean.fontSizeSp)
            .putString(AppearanceKeys.LINE_HEIGHT, clean.effectiveLineHeightId)
            .putString(AppearanceKeys.MARGIN, clean.effectiveMarginId)
            .putInt(AppearanceKeys.WORD_LIMIT, clean.wordLimit)
            .putString(AppearanceKeys.ALIGNMENT, clean.alignment.name)
            .putBoolean(AppearanceKeys.LEFT_HANDED, clean.leftHanded)
        if (synchronous) {
            editor.commit()
        } else {
            editor.apply()
        }
    }

    fun exportToJson(preferences: SharedPreferences): JSONObject =
        exportToJson(read(preferences))

    fun exportToJson(style: AppearanceStyle): JSONObject = JSONObject().apply {
        AppearanceBackupCodec.toMap(style).forEach { (key, value) -> put(key, value) }
    }

    fun importFromJson(
        settingsJson: JSONObject?,
        fallback: AppearanceStyle = AppearanceStyle(),
    ): AppearanceStyle? {
        if (settingsJson == null) return null
        val map = LinkedHashMap<String, Any?>()
        for (key in AppearanceKeys.ALL) {
            if (settingsJson.has(key) && !settingsJson.isNull(key)) {
                map[key] = settingsJson.opt(key)
            }
        }
        return AppearanceBackupCodec.fromMap(map, fallback = fallback)
    }

    fun applyImported(
        preferences: SharedPreferences,
        imported: AppearanceStyle,
        synchronous: Boolean = false,
        onApplied: (AppearanceStyle) -> Unit = {},
    ) {
        val clean = imported.sanitized()
        write(preferences, clean, synchronous = synchronous)
        onApplied(clean)
    }
}

internal class AppearanceStore(private val preferences: SharedPreferences) {
    private val mutableState = MutableStateFlow(AppearancePreferences.read(preferences))
    val state: StateFlow<AppearanceStyle> = mutableState.asStateFlow()

    fun update(style: AppearanceStyle, synchronous: Boolean = false): AppearanceStyle {
        val clean = style.sanitized()
        AppearancePreferences.write(preferences, clean, synchronous = synchronous)
        mutableState.value = clean
        return clean
    }

    fun setTheme(theme: AppTheme): AppearanceStyle =
        update(mutableState.value.withTheme(theme))

    fun setLegacyDark(dark: Boolean): AppearanceStyle =
        update(mutableState.value.withTheme(AppTheme.fromLegacyDark(dark)))

    fun syncCommitted(style: AppearanceStyle): AppearanceStyle {
        val clean = style.sanitized()
        mutableState.value = clean
        return clean
    }
}
