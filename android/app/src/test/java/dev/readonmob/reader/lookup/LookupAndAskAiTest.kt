package dev.readonmob.reader.lookup

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class LookupAndAskAiTest {
    private val testId = "lookup"
    private lateinit var context: Context
    private lateinit var dir: File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        dir = File(context.cacheDir, testId).apply { check(mkdirs()) }
    }

    @After
    fun tearDown() {
        context.deleteSharedPreferences(testId)
        dir.deleteRecursively()
    }

    @Test
    fun englishAndPackImport() = runBlocking {
        val dictionary = OfflineDictionary(context, File(dir, "dicts"))
        try {
            val packs = dictionary.installedPacks()
            assertEquals(listOf("en"), packs.map { it.language })
            assertEquals("en-wiktionary-compact-2026-10-01", packs.single().editionId)
            assertEquals(172_049, packs.single().entryCount)

            val exact = dictionary.lookup("Lantern,")
            assertTrue(exact.isNotEmpty())
            assertEquals("lantern", exact.first().headword)
            assertNotNull(exact.first().pronunciation)
            assertTrue(exact.first().senses.isNotEmpty())
            assertTrue(exact.first().meanings.first().contains("light", ignoreCase = true))

            val inflected = dictionary.lookup("lanterns")
            assertTrue(inflected.isNotEmpty())
            assertEquals("lantern", inflected.first().headword)
            assertEquals(DictionaryMatchKind.FORM, inflected.first().matchKind)

            val spanishFile = File(dir, "es.json").apply {
                writeText(
                    """{"language":"es","name":"Spanish","entries":{"rio":{"pronunciation":"/ˈri.o/","meanings":["n. River."]}}}""",
                )
            }
            val imported = dictionary.importPack(Uri.fromFile(spanishFile))
            assertEquals("es", imported.language)
            assertEquals(listOf("en", "es"), dictionary.installedPacks().map { it.language })

            val spanishHit = dictionary.lookupDetailed("rio", DictionaryQueryOptions(language = "es")).results.single()
            assertEquals("Spanish", spanishHit.languageName)
            assertEquals("/ˈri.o/", spanishHit.pronunciation)

            assertTrue(dictionary.removePack("es"))
            assertFalse(dictionary.removePack("en"))
            assertTrue(dictionary.lookupDetailed("rio", DictionaryQueryOptions(language = "es")).isMiss)
        } finally {
            dictionary.close()
        }
    }

    @Test
    fun persistsPreferredAiTargetAndBuildsSelectedTextIntent() {
        val prefs = context.getSharedPreferences(testId, Context.MODE_PRIVATE)
        val handoff = AskAiHandoff(context, prefs)
        assertNull(handoff.savedTarget())

        val app = AiTarget.InstalledApp("com.example.ai", "com.example.ai.ShareActivity", "Example AI")
        handoff.saveTarget(app)
        assertEquals(app, handoff.savedTarget())

        val intent = handoff.buildIntent(app, "What does this metaphor mean?")
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("What does this metaphor mean?", intent.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals("com.example.ai", intent.component?.packageName)
        assertFalse(handoff.isAvailable(app))

        val assistant = AiTarget.DeviceAssistant("Device assistant")
        handoff.saveTarget(assistant)
        val assistIntent = handoff.buildIntent(assistant, "ephemeral")
        assertEquals(Intent.ACTION_ASSIST, assistIntent.action)
        assertNotNull(assistIntent.getStringExtra(Intent.EXTRA_TEXT))

        handoff.clearTarget()
        assertNull(handoff.savedTarget())
    }
}
