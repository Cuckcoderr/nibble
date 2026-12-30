package dev.readonmob.reader

import android.content.ActivityNotFoundException
import androidx.activity.result.ActivityResultLauncher

/** Opens the phone's own page for choosing a file. Answers false on a phone without one, where a plain launch stops the app. */
internal fun <I> ActivityResultLauncher<I>.launchIfThere(input: I): Boolean = try {
    launch(input)
    true
} catch (_: ActivityNotFoundException) {
    false
}
