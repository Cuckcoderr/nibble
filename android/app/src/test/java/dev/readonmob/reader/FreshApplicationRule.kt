package dev.readonmob.reader

import androidx.lifecycle.ViewModelProvider
import org.junit.rules.ExternalResource

/** Robolectric replaces the application between tests. AndroidX can still hold its old database. */
internal class FreshApplicationRule : ExternalResource() {
    override fun before() = resetViewModelFactory()
    override fun after() = resetViewModelFactory()

    private fun resetViewModelFactory() {
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply {
            isAccessible = true
            set(null, null)
        }
    }
}
