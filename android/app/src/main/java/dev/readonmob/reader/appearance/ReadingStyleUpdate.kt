package dev.readonmob.reader.appearance

import android.content.SharedPreferences
import dev.readonmob.reader.text.TextAlignment

/**
 * Keeps a current reader's page unchanged when the starting reading style changes.
 * Settings are saved only after the reader changes one, so a reader who never did has nothing saved.
 */
internal object ReadingStyleUpdate {
    private const val DONE_KEY = "reading_style_update_1_done"

    /** The starting values of version 1.3.0. */
    private val previousStart: Map<String, Any> = linkedMapOf(
        AppearanceKeys.FONT to ReadingFont.SYSTEM_SERIF.id,
        AppearanceKeys.FONT_SIZE to 20,
        AppearanceKeys.LINE_HEIGHT to ReadingLineHeight.STANDARD.id,
        AppearanceKeys.MARGIN to ReadingMargin.STANDARD.id,
        AppearanceKeys.WORD_LIMIT to 50,
        AppearanceKeys.ALIGNMENT to TextAlignment.LEFT.name,
    )

    fun valuesToKeep(saved: Map<String, Any?>): Map<String, Any> = previousStart.filterKeys { saved[it] == null }

    /** Runs once, before the database opens, because opening it creates the file [hasLibrary] looks for. */
    fun applyOnce(preferences: SharedPreferences, hasLibrary: () -> Boolean) {
        if (preferences.getBoolean(DONE_KEY, false)) return
        val editor = preferences.edit()
        if (hasLibrary()) {
            for ((key, value) in valuesToKeep(preferences.all)) {
                if (value is Int) editor.putInt(key, value) else editor.putString(key, value.toString())
            }
        }
        // Written before the database exists. A new reader must not look like a current one next time.
        editor.putBoolean(DONE_KEY, true).commit()
    }
}
