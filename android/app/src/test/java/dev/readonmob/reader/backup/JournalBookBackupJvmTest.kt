package dev.readonmob.reader.backup

import android.content.Context
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalLook
import dev.readonmob.reader.data.JournalLooks
import dev.readonmob.reader.data.JournalPlace
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.OldJournalCover
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.rows
import dev.readonmob.reader.data.uuid
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JournalBookBackupJvmTest {
    private lateinit var context: Context
    private lateinit var folder: File
    private lateinit var phone: ReaderDatabase
    private lateinit var clean: ReaderDatabase
    private val tables = listOf("journal_sections", "journal_entries", "journal_books")
    private val days = JournalLook(uuid(1), "oxblood", "Old name", 70)
    private val trips = JournalLook(uuid(2), "sand", updatedAtMillis = 80, place = JournalPlace(.5f, 1.25f, .25f, 3))

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        folder = File(context.cacheDir, "journal-books-${UUID.randomUUID()}").apply { check(mkdirs()) }
        phone = open(); clean = open()
    }

    @After
    fun tearDown() {
        phone.close(); clean.close(); folder.deleteRecursively()
    }

    private fun open() = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java).allowMainThreadQueries().build()
    private fun manager(db: ReaderDatabase) = LocalBackupManager(
        context, db, context.getSharedPreferences("journal-${System.identityHashCode(db)}", 0), libraryDirectory = File(folder, "${System.identityHashCode(db)}"),
    )
    private suspend fun export(db: ReaderDatabase) =
        File(folder, "${UUID.randomUUID()}.zip").also { manager(db).exportBackupToFile(it, includeEpubs = false) }
    private suspend fun restore(db: ReaderDatabase, archive: File, choice: RestoreConflictChoice = RestoreConflictChoice.KEEP_EXISTING): Int {
        val preview = manager(db).previewBackupFromFile(archive)
        manager(db).applyRestore(preview, choice)
        return preview.summary.journalConflictCount
    }
    private fun manifest(archive: File) = ZipFile(archive).use { JSONObject(it.getInputStream(it.getEntry("manifest.json")).bufferedReader().readText()) }
    private fun archive(manifest: JSONObject) = File(folder, "${UUID.randomUUID()}.zip").also { file ->
        ZipOutputStream(file.outputStream()).use { it.putNextEntry(ZipEntry("manifest.json")); it.write(manifest.toString().toByteArray()); it.closeEntry() }
    }
    private fun snapshot(db: ReaderDatabase) = tables.associateWith(db::rows)
    private suspend fun looks(db: ReaderDatabase) = db.journalBookDao().looks()

    private suspend fun fill(db: ReaderDatabase, vararg looks: JournalLook = arrayOf(days, trips)) {
        db.readerDao().insertJournalSectionIgnore(JournalSectionEntity(uuid(2), "Trips", 1, 2))
        db.readerDao().insertJournalSectionIgnore(JournalSectionEntity(uuid(1), "Days", 0, 1))
        db.readerDao().insertJournalEntryIgnore(JournalEntryEntity(uuid(11), uuid(1), null, null, null, "A passage", "A page", 0, 5, 6))
        looks.forEach { db.journalBookDao().put(it) }
    }

    /** What app version 1.3.0 wrote: one cover and no journal books. */
    private suspend fun oldArchive(cover: JSONObject?): File {
        val source = open()
        try {
            fill(source, days)
            return archive(manifest(export(source)).apply {
                remove("journalBooks")
                cover?.let { put("journalAppearance", it) }
            })
        } finally {
            source.close()
        }
    }
    private val oldCover = OldJournalCover("forest", "Field notes")
    private fun sticker(number: Int) = JSONObject().put("id", uuid(number)).put("asset", "aviary.sticker.1")
        .put("x", .3).put("y", .2).put("width", .15).put("rotation", 5).put("layer", number)
    private fun oldBoard() = JSONObject().put("leather", oldCover.color).put("title", oldCover.title).put("paper", "ruled").put("font", "system_serif")
        .put("trimId", "desk.trim").put("stickers", JSONArray(listOf(sticker(21), sticker(23))))

    @Test
    fun everyBookComesBackWithItsLookAndTheSecondRestoreChangesNothing() = runBlocking {
        fill(phone)
        val archive = export(phone)
        assertEquals(0, restore(clean, archive))
        assertEquals(snapshot(phone), snapshot(clean))
        for (choice in RestoreConflictChoice.entries) {
            assertEquals(0, restore(clean, archive, choice))
            assertEquals(snapshot(phone), snapshot(clean))
        }
    }

    @Test
    fun aDifferentLookIsOneConflictForEachBookAndTheChoiceDecidesAllOfIt() = runBlocking {
        fill(phone)
        val archive = export(phone)
        val mine = days.copy(cloth = "navy", updatedAtMillis = 90)
        clean.close(); clean = open()
        fill(clean, mine, trips)
        assertEquals(1, restore(clean, archive))
        assertEquals(listOf(mine, trips), looks(clean))
        repeat(2) { assertEquals(if (it == 0) 1 else 0, restore(clean, archive, RestoreConflictChoice.USE_BACKUP)) }
        assertEquals(listOf(days, trips), looks(clean))
    }

    @Test
    fun aLookThatTheAppChoseGivesWayWithoutAQuestion() = runBlocking {
        fill(phone)
        val start = JournalLooks.start(uuid(1), emptyList())
        fill(clean, start, trips)
        assertEquals(0, restore(clean, export(phone)))
        assertEquals(days, looks(clean).first())
    }

    @Test
    fun aLookThatTheAppChoseInABackupNeverReplacesTheReadersOwn() = runBlocking {
        val start = JournalLooks.start(uuid(1), emptyList())
        fill(phone, start, trips)
        val archive = export(phone)
        fill(clean, days, trips)
        for (choice in RestoreConflictChoice.entries) {
            assertEquals(0, restore(clean, archive, choice))
            assertEquals(days, looks(clean).first())
        }
    }

    @Test
    fun theOldCoverInAnOldArchiveGoesToItsFirstSection() = runBlocking {
        val old = oldArchive(oldBoard())
        for (choice in RestoreConflictChoice.entries) {
            assertEquals(0, restore(clean, old, choice))
            val (first, second) = looks(clean)
            assertEquals(JournalLooks.fromCover(uuid(1), oldCover), first)
            assertEquals(JournalLooks.start(uuid(2), listOf(first)), second)
        }
        fill(phone)
        assertEquals(1, restore(phone, old))
        assertEquals(listOf(days, trips), looks(phone))
        restore(phone, old, RestoreConflictChoice.USE_BACKUP)
        assertEquals(JournalLooks.fromCover(uuid(1), oldCover), looks(phone).first())
        assertEquals(trips, looks(phone).last())
        assertEquals(0, restore(phone, old))
    }

    @Test
    fun aMinimalVersionOneArchiveGivesEachSectionAStartingLook() = runBlocking {
        val minimal = archive(manifest(oldArchive(null)).let { full ->
            JSONObject().apply {
                for (key in full.keys()) if (key !in setOf("settings", "goalRevisions", "goalPeriods", "bookCategories", "usualCategories", "highlights")) put(key, full.get(key))
            }
        })
        repeat(2) { assertEquals(0, restore(clean, minimal)) }
        assertEquals(listOf("navy", "chestnut"), looks(clean).map { it.cloth })
        assertEquals("A page", clean.readerDao().allJournalEntries().single().reflection)
    }

    /** What the versions with badges and stickers wrote. The rest of the archive comes back, and these are left out. */
    @Test
    fun anArchiveWithBadgesAndStickersRestoresWithoutThem() = runBlocking {
        fill(phone)
        val old = manifest(export(phone)).apply {
            for (i in 0 until getJSONArray("journalBooks").length()) getJSONArray("journalBooks").getJSONObject(i).put("stamp", "desk.sticker.3")
                .put("edge", "desk.trim").put("paper", "ruled").put("font", "system_serif").put("stickers", JSONArray(listOf(sticker(21), sticker(22))))
            put("journalAppearance", oldBoard())
            put("earnedBadges", JSONArray(listOf(JSONObject().put("badgeId", "first_read").put("earnedAtMillis", 8L).put("grantKind", "live").put("seen", true))))
            getJSONObject("settings").put("packChoices", JSONObject().put("noteCorner", "aviary.corner").put("quoteFrame", "desk.frame"))
        }
        for (choice in RestoreConflictChoice.entries) {
            assertEquals(0, restore(clean, archive(old), choice))
            assertEquals(snapshot(phone), snapshot(clean))
        }
    }

    @Test
    fun aDamagedBookIsRefusedBeforeAnythingChanges() = runBlocking {
        fill(phone)
        val good = manifest(export(phone)).toString()
        fun JSONObject.first() = getJSONArray("journalBooks").getJSONObject(0)
        val damage: List<(JSONObject) -> Unit> = listOf(
            { it.first().put("sectionId", uuid(77)) },
            { it.first().put("cloth", "") },
            { it.first().put("sectionId", uuid(2)) },
            { it.getJSONArray("journalBooks").getJSONObject(1).getJSONObject("place").put("x", 4) },
        )
        for (change in damage) {
            val broken = archive(JSONObject(good).also(change))
            assertTrue(runCatching { restore(clean, broken) }.exceptionOrNull() is BackupFormatException)
            assertTrue(clean.readerDao().journalSections().isEmpty())
        }
    }
}
