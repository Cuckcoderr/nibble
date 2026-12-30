package dev.readonmob.reader

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mechanical harness guardrails enforced on every fast JVM test run.
 * Keeps design tokens, Room migrations, offline privacy, Compose 1.13 APIs, and file entropy from drifting.
 */
class ArchitectureGuardrailsJvmTest {
    private val appDir: File = findAppDir()
    private val mainJavaDir: File = File(appDir, "src/main/java/dev/readonmob/reader")

    @Test
    fun enforcesRoomSchemaExportAndCompleteMigrationChain() {
        val dbSource = File(mainJavaDir, "data/ReaderDatabase.kt").readText()
        val versionMatch = Regex("""version\s*=\s*(\d+)""").find(dbSource)
        assertTrue("Could not find @Database version in ReaderDatabase.kt", versionMatch != null)
        val version = versionMatch!!.groupValues[1].toInt()
        assertTrue("Room exportSchema must stay enabled", dbSource.contains("exportSchema = true"))
        assertFalse(
            "Destructive migrations are forbidden; preserve user data across upgrades",
            dbSource.contains("fallbackToDestructiveMigration"),
        )

        val schemaDir = File(appDir, "schemas/dev.readonmob.reader.data.ReaderDatabase")
        for (v in 1..version) {
            val schemaFile = File(schemaDir, "$v.json")
            assertTrue("Missing exported Room schema file: ${schemaFile.path}", schemaFile.isFile)
        }
        for (v in 1 until version) {
            val migrationName = "MIGRATION_${v}_${v + 1}"
            assertTrue("Missing $migrationName definition in ReaderDatabase.kt", dbSource.contains("val $migrationName"))
            assertTrue("Missing $migrationName in addMigrations(...)", dbSource.contains(migrationName))
        }
    }

    @Test
    fun bansHardcodedColorsOutsideTokenAndCatalogFiles() {
        val allowedColorFiles = setOf("ReaderTokens.kt")
        val rawColorRegex = Regex("""Color\(\s*0x[0-9A-Fa-f]+|Color\.parseColor\(""")
        val violations = mainKotlinFiles()
            .filter { it.name !in allowedColorFiles }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { idx, line ->
                    if (rawColorRegex.containsMatchIn(line)) "${file.name}:${idx + 1}: ${line.trim()}" else null
                }
            }
        assertTrue(
            "Hardcoded color literals must live in ReaderTokens.kt, found:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun filledButtonsUseTheSharedMainButton() {
        val direct = Regex("""(?<![A-Za-z.])Button\(""")
        val violations = mainKotlinFiles().filter { it.name != "ReaderControls.kt" && direct.containsMatchIn(it.readText()) }.map { it.name }
        assertTrue("Use MainButton. A Material Button is blue, and blue means the current place or choice. Found in: $violations", violations.isEmpty())
    }

    /** Without the shared size, a dialog can touch the edges of the screen. */
    @Test
    fun everyAlertDialogTakesTheSharedRoom() {
        val dialog = Regex("""(?<![A-Za-z])AlertDialog\(""")
        val violations = mainKotlinFiles().filter { file ->
            val text = file.readText()
            dialog.findAll(text).count() > text.split("modifier = Modifier.dialogRoom()").size - 1
        }.map { it.name }
        assertTrue("Give each AlertDialog modifier = Modifier.dialogRoom(). Missing in: $violations", violations.isEmpty())
    }

    @Test
    fun everyTextStyleNamesABundledFont() {
        val fontFiles = setOf("ReaderType.kt", "ReadingFonts.kt")
        // A TextStyle without a family falls back to the phone's font, so new styles start from ReaderType.
        val unnamed = Regex("""FontFamily\.(Serif|SansSerif|Monospace|Cursive|Default)|(?<![A-Za-z.])TextStyle\(""")
        val violations = mainKotlinFiles().filter { it.name !in fontFiles }.flatMap { file ->
            file.readLines().mapIndexedNotNull { idx, line -> if (unnamed.containsMatchIn(line)) "${file.name}:${idx + 1}: ${line.trim()}" else null }
        }
        assertTrue("Use ReaderType.ui, title or book. Found:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    /** A MaterialTheme without the app's typography gives every dialog the phone's own font. */
    @Test
    fun onlyReaderThemeSetsMaterialsTheme() {
        val direct = Regex("""(?<![A-Za-z.])MaterialTheme\(""")
        val violations = mainKotlinFiles().filter { it.name != "ReaderTheme.kt" && direct.containsMatchIn(it.readText()) }.map { it.name }
        assertTrue("Use ReaderTheme. Found in: $violations", violations.isEmpty())
    }

    @Test
    fun onlyReaderHapticsAsksThePhoneToVibrate() {
        val direct = Regex("""HapticFeedback|HapticFeedbackConstants|VibrationEffect""")
        val violations = mainKotlinFiles().filter { it.name != "ReaderHaptics.kt" && direct.containsMatchIn(it.readText()) }.map { it.name }
        assertTrue("Use a kind from ReaderHaptics. Found in: $violations", violations.isEmpty())
    }

    @Test
    fun bansDeprecatedLocalTextToolbarOnCompose113() {
        val violations = mainKotlinFiles().filter { it.readText().contains("LocalTextToolbar") }.map { it.name }
        assertTrue(
            "LocalTextToolbar is ignored by Compose 1.13 SelectionContainer; use TextContextMenu modifiers instead. Found in: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun enforcesOfflineOnlyManifestWithoutNetworkPermissions() {
        val manifest = File(appDir, "src/main/AndroidManifest.xml").readText()
        assertFalse("App must remain 100% offline (no INTERNET permission)", manifest.contains("android.permission.INTERNET"))
        assertFalse("App must remain 100% offline (no ACCESS_NETWORK_STATE)", manifest.contains("ACCESS_NETWORK_STATE"))
    }

    @Test
    fun enforcesPureKotlinDomainBoundaries() {
        val pureDomainFiles = listOf(
            File(mainJavaDir, "Sha256.kt"),
            File(mainJavaDir, "epub/ArchivePath.kt"),
            File(mainJavaDir, "epub/EpubManifest.kt"),
            File(mainJavaDir, "epub/EpubImportController.kt"),
            File(mainJavaDir, "library/LibraryState.kt"),
            File(mainJavaDir, "text/ReadingCreditTracker.kt"),
            File(mainJavaDir, "profile/ReadingRecords.kt"),
        )
        for (file in pureDomainFiles) {
            val androidImports = file.readLines().filter {
                it.trimStart().startsWith("import android.") || it.trimStart().startsWith("import androidx.")
            }
            assertTrue(
                "${file.name} must remain pure Kotlin (no Android or AndroidX imports for fast JVM tests), found: $androidImports",
                androidImports.isEmpty(),
            )
        }
    }

    @Test
    fun enforcesNoDuplicateStringResourceKeys() {
        val stringsXml = File(appDir, "src/main/res/values/strings.xml").readText()
        val names = Regex("""<string\s+name="([^"]+)"""").findAll(stringsXml).map { it.groupValues[1] }.toList()
        val duplicates = names.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        assertEquals("Duplicate string keys in strings.xml", emptySet<String>(), duplicates)
    }

    @Test
    fun enforcesFileSizeEntropyBudget() {
        val limit = 500
        val oversized = mainKotlinFiles().mapNotNull { file ->
            val count = file.readLines().size
            if (count > limit) "${file.name} ($count lines > limit $limit)" else null
        }
        assertTrue(
            "Files exceeded entropy line budget (split into focused files):\n${oversized.joinToString("\n")}",
            oversized.isEmpty(),
        )
    }

    private fun mainKotlinFiles(): List<File> =
        mainJavaDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun findAppDir(): File {
        val candidates = listOf(
            File(".").canonicalFile,
            File("app").canonicalFile,
            File("android/app").canonicalFile,
        )
        return candidates.firstOrNull { File(it, "src/main/AndroidManifest.xml").isFile }
            ?: error("Could not locate android/app directory from ${File(".").canonicalPath}")
    }
}
