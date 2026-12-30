package dev.readonmob.reader.backup

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.ReaderDatabase
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Before

abstract class BackupTestFiles {
    protected val testId = "backup-${UUID.randomUUID()}"
    protected lateinit var context: Context
    protected lateinit var rootDir: File
    protected lateinit var sourceDb: ReaderDatabase
    protected lateinit var targetDb: ReaderDatabase

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        rootDir = File(context.cacheDir, testId).apply { check(mkdirs()) }
        sourceDb = ReaderDatabase.open(context, "$testId-src.db")
        targetDb = ReaderDatabase.open(context, "$testId-dst.db")
    }

    @After
    fun tearDown() {
        sourceDb.close()
        targetDb.close()
        context.deleteDatabase("$testId-src.db")
        context.deleteDatabase("$testId-dst.db")
        context.deleteSharedPreferences("$testId-src")
        context.deleteSharedPreferences("$testId-dst")
        rootDir.deleteRecursively()
    }
}
