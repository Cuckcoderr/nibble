package dev.readonmob.reader.lookup

import android.content.Context
import android.net.Uri
import dev.readonmob.reader.AndroidHostTest
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class LegacyJsonDictionaryStoreJvmTest {
    private lateinit var context: Context
    private lateinit var tempDir: File
    private lateinit var packs: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        tempDir = Files.createTempDirectory("legacy-dict-store-test").toFile()
        packs = File(tempDir, "dicts")
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun aFailedReplacementKeepsTheOldDictionary() {
        LegacyJsonDictionaryStore(context, packs).importPack(pack("casa"))
        val failing = LegacyJsonDictionaryStore(context, packs, rename = { _, _ -> false })

        assertThrows(IOException::class.java) { failing.importPack(pack("perro")) }

        val kept = LegacyJsonDictionaryStore(context, packs).loadAll().single()
        assertEquals(setOf("casa"), kept.entries.keys)
        assertEquals(emptyList<String>(), fileNames().filter { ".tmp." in it })
    }

    @Test
    fun aReplacementWorksWhereARenameDoesNotOverwrite() {
        val store = LegacyJsonDictionaryStore(
            context,
            packs,
            rename = { from, to -> !to.exists() && from.renameTo(to) },
        )
        store.importPack(pack("casa"))
        store.importPack(pack("perro"))

        assertEquals(setOf("perro"), store.loadAll().single().entries.keys)
        assertEquals(listOf("es.json"), fileNames())
    }

    private fun fileNames(): List<String> = packs.list().orEmpty().sorted()

    private fun pack(word: String): Uri {
        val file = File(tempDir, "$word.json")
        file.writeText(
            """{"language":"es","name":"Spanish","entries":{"$word":{"meanings":["n. House."]}}}""",
        )
        return Uri.fromFile(file)
    }
}
