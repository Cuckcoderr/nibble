package dev.readonmob.reader.text

import android.content.SharedPreferences

/** The reader's own speed in words per minute, learned from steady reading and carried in backups once learned. */
internal object ReadingPace {
    const val KEY = "observed_wpm"

    fun saved(preferences: SharedPreferences?): Double =
        (preferences?.getFloat(KEY, ReadingCreditTracker.DEFAULT_WPM.toFloat()) ?: ReadingCreditTracker.DEFAULT_WPM.toFloat()).toDouble()
}
