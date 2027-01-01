package dev.readonmob.reader

import android.graphics.ColorFilter
import android.graphics.MaskFilter
import android.graphics.Paint
import android.graphics.Shader
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Two threads paint covers at the same time. Android makes the inside of a color filter when it is first used, without a lock.
 * One gray filter for all painters closed the app once, right after its start: one thread let go what the other still used.
 */
class HardcoverThreadsJvmTest {
    @Test
    fun paintersShareNoDrawingObject() {
        val drawing = listOf(ColorFilter::class.java, MaskFilter::class.java, Paint::class.java, Shader::class.java)
        val shared = HardcoverPainter::class.java.declaredFields
            .filter { field -> Modifier.isStatic(field.modifiers) && drawing.any { it.isAssignableFrom(field.type) } }
        assertEquals("Each painter needs its own", emptyList<String>(), shared.map { it.name })
    }
}
