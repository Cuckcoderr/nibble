package dev.readonmob.reader

import android.content.ActivityNotFoundException
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileChooserJvmTest {
    private class Chooser(private val there: Boolean) : ActivityResultLauncher<Array<String>>() {
        var asked = 0
        override val contract: ActivityResultContract<Array<String>, *> = ActivityResultContracts.OpenDocument()

        override fun launch(input: Array<String>, options: ActivityOptionsCompat?) {
            asked++
            if (!there) throw ActivityNotFoundException()
        }

        override fun unregister() = Unit
    }

    @Test
    fun aPhoneWithoutAFileChooserDoesNotStopTheApp() = assertFalse(Chooser(there = false).launchIfThere(arrayOf("*/*")))

    @Test
    fun theFileChooserOpensOnce() {
        val chooser = Chooser(there = true)
        assertTrue(chooser.launchIfThere(arrayOf("*/*")))
        assertEquals(1, chooser.asked)
    }
}
