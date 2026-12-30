package dev.readonmob.reader

import android.os.Looper
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class SystemMotionScaleRobolectricTest {
    private val app = RuntimeEnvironment.getApplication()
    private val setting = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)

    @Test
    fun manyIconsShareOneWatcherAndHearAChange() {
        val asked = List(20) { SystemMotionScale.of(app) }
        assertEquals(1, shadowOf(app.contentResolver).getContentObservers(setting).size)
        assertEquals(1f, asked.last().scale)

        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        app.contentResolver.notifyChange(setting, null)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(List(20) { 0f }, asked.map { it.scale })
    }
}
