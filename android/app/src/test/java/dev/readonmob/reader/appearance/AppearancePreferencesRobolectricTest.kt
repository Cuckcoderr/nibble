package dev.readonmob.reader.appearance

import android.content.Context
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.ResourceFont
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.text.TextAlignment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class AppearancePreferencesRobolectricTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun migratesLegacyPreferencesAndKeepsLegacyDarkSynchronized() {
        val prefs = context.getSharedPreferences("appearance-migrate-test", Context.MODE_PRIVATE)
        prefs.edit().clear()
            .putBoolean(ReaderApplication.KEY_DARK_THEME, true)
            .putInt(AppearanceKeys.FONT_SIZE, 26)
            .putInt(AppearanceKeys.WORD_LIMIT, 70)
            .putBoolean(AppearanceKeys.LEFT_HANDED, true)
            .putString(AppearanceKeys.ALIGNMENT, TextAlignment.RIGHT.name)
            .commit()

        val store = AppearanceStore(prefs)
        assertEquals(AppTheme.DARK, store.state.value.theme)
        assertTrue(store.state.value.dark)
        assertEquals(26, store.state.value.fontSizeSp)
        assertEquals(70, store.state.value.wordLimit)
        assertTrue(store.state.value.leftHanded)
        assertEquals(TextAlignment.RIGHT, store.state.value.alignment)

        // Switching to Cream updates legacy dark to false.
        store.setTheme(AppTheme.CREAM)
        assertEquals(AppTheme.CREAM, store.state.value.theme)
        assertFalse(prefs.getBoolean(ReaderApplication.KEY_DARK_THEME, true))
        assertEquals("sepia", prefs.getString(AppearanceKeys.THEME, null))

        // Switching to Dark updates legacy dark to true.
        store.setTheme(AppTheme.DARK)
        assertEquals(AppTheme.DARK, store.state.value.theme)
        assertTrue(prefs.getBoolean(ReaderApplication.KEY_DARK_THEME, false))
        assertEquals("dark", prefs.getString(AppearanceKeys.THEME, null))

        // Legacy setDarkTheme(false) switches back to Light and syncs both keys.
        store.setLegacyDark(false)
        assertEquals(AppTheme.LIGHT, store.state.value.theme)
        assertFalse(prefs.getBoolean(ReaderApplication.KEY_DARK_THEME, true))
        assertEquals("paper", prefs.getString(AppearanceKeys.THEME, null))
    }

    @Test
    fun exportsAndRestoresJsonIdempotentlyIncludingLegacyV1Backups() {
        val srcPrefs = context.getSharedPreferences("appearance-src", Context.MODE_PRIVATE)
        val dstPrefs = context.getSharedPreferences("appearance-dst", Context.MODE_PRIVATE)
        srcPrefs.edit().clear().commit()
        dstPrefs.edit().clear().commit()

        val expected = AppearanceStyle(
            theme = AppTheme.DARK,
            font = ReadingFont.LITERATA,
            fontSizeSp = 24,
            lineHeight = ReadingLineHeight.RELAXED,
            margin = ReadingMargin.WIDE,
            wordLimit = 65,
            alignment = TextAlignment.JUSTIFY,
            leftHanded = true,
        )
        AppearancePreferences.write(srcPrefs, expected, synchronous = true)

        val json = AppearancePreferences.exportToJson(srcPrefs)
        assertTrue(json.getBoolean(AppearanceKeys.DARK))
        assertEquals("dark", json.getString(AppearanceKeys.THEME))

        val firstImport = requireNotNull(AppearancePreferences.importFromJson(json))
        AppearancePreferences.applyImported(dstPrefs, firstImport)
        val afterFirst = AppearancePreferences.read(dstPrefs)
        assertEquals(expected, afterFirst)
        assertTrue(dstPrefs.getBoolean(ReaderApplication.KEY_DARK_THEME, false))

        // Second restore of exact same JSON is idempotent.
        val secondImport = requireNotNull(AppearancePreferences.importFromJson(json, fallback = afterFirst))
        AppearancePreferences.applyImported(dstPrefs, secondImport)
        assertEquals(expected, AppearancePreferences.read(dstPrefs))
    }

    @Test
    fun bundledFontNoticeAssetsAreReadableOffline() {
        val notices = FontNoticesLoader.load(context.assets)
        assertTrue(notices.summary.contains("Literata"))
        assertTrue(notices.summary.contains("Atkinson Hyperlegible Next"))
        assertTrue(notices.literataLicense.contains("SIL OPEN FONT LICENSE"))
        assertTrue(notices.literataAuthors.isNotBlank())
        assertTrue(notices.atkinsonLicense.contains("SIL OPEN FONT LICENSE"))
        assertTrue(notices.atkinsonAuthors.isNotBlank())
        assertTrue(notices.summary.contains("Rubik"))
        assertTrue(notices.rubikLicense.contains("SIL OPEN FONT LICENSE"))
        assertTrue(notices.rubikAuthors.isNotBlank())
    }

    @Test
    fun theFontSummaryNamesEveryFontAndLicenseAndNoFileOfTheApp() {
        val summary = FontNoticesLoader.load(context.assets).summary
        listOf("====", "res/font", ".ttf (", "_ofl.txt", "_authors.txt").forEach {
            assertFalse("The summary shows $it", summary.contains(it))
        }
        listOf(
            "Literata (Version 3.103",
            "Copyright 2017 The Literata Project Authors (https://github.com/googlefonts/literata)",
            "Tag: 3.103 (commit 0c2761b727a1b3a7cffd313c37f0f5163dfc7a63)",
            "Atkinson Hyperlegible Next (Version 2.001)",
            "Copyright 2020-2024 The Atkinson Hyperlegible Next Project Authors (https://github.com/googlefonts/atkinson-hyperlegible-next)",
            "Commit: 7925f50f649b3813257faf2f4c0b381011f434f1",
            "Rubik (Version 2.300",
            "Copyright 2015 The Rubik Project Authors (https://github.com/googlefonts/rubik)",
            "Commit: e337a5f69a9bea30e58d05bd40184d79cc099628",
            "Cut to fixed weights 400, 500, 600 and 700 with fontTools.",
        ).forEach { assertTrue("The summary misses $it", summary.contains(it)) }
        // Each of the three fonts names its license.
        assertEquals(3, summary.split("License:\nSIL Open Font License, Version 1.1").size - 1)
    }

    @Test
    fun readingFontsWireSystemAndBundledStaticRegularSemiBoldResourcesWithFallback() {
        assertEquals(FontFamily.Serif, ReadingFonts.fontFamily(ReadingFont.SYSTEM_SERIF))
        assertEquals(FontFamily.SansSerif, ReadingFonts.fontFamily(ReadingFont.SYSTEM_SANS))

        val literata = ReadingFonts.fontFamily(ReadingFont.LITERATA) as FontListFontFamily
        val literataFonts = literata.fonts.filterIsInstance<ResourceFont>()
        assertEquals(3, literataFonts.size)
        assertEquals(R.font.rom_literata_regular, literataFonts[0].resId)
        assertEquals(FontWeight.Normal, literataFonts[0].weight)
        assertEquals(FontLoadingStrategy.OptionalLocal, literataFonts[0].loadingStrategy)
        assertEquals(R.font.rom_literata_medium, literataFonts[1].resId)
        assertEquals(FontWeight.Medium, literataFonts[1].weight)
        assertEquals(FontLoadingStrategy.OptionalLocal, literataFonts[1].loadingStrategy)
        assertEquals(R.font.rom_literata_semibold, literataFonts[2].resId)
        assertEquals(FontWeight.SemiBold, literataFonts[2].weight)
        assertEquals(FontLoadingStrategy.OptionalLocal, literataFonts[2].loadingStrategy)

        val atkinson = ReadingFonts.fontFamily(ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT) as FontListFontFamily
        val atkinsonFonts = atkinson.fonts.filterIsInstance<ResourceFont>()
        assertEquals(3, atkinsonFonts.size)
        assertEquals(R.font.rom_atkinson_hyperlegible_next_regular, atkinsonFonts[0].resId)
        assertEquals(FontWeight.Normal, atkinsonFonts[0].weight)
        assertEquals(FontLoadingStrategy.OptionalLocal, atkinsonFonts[0].loadingStrategy)
        assertEquals(R.font.rom_atkinson_hyperlegible_next_medium, atkinsonFonts[1].resId)
        assertEquals(FontWeight.Medium, atkinsonFonts[1].weight)
        assertEquals(FontLoadingStrategy.OptionalLocal, atkinsonFonts[1].loadingStrategy)
        assertEquals(R.font.rom_atkinson_hyperlegible_next_semibold, atkinsonFonts[2].resId)
        assertEquals(FontWeight.SemiBold, atkinsonFonts[2].weight)
        assertEquals(FontLoadingStrategy.OptionalLocal, atkinsonFonts[2].loadingStrategy)

        val rubikFonts = (ReadingFonts.rubikFamily as FontListFontFamily).fonts.filterIsInstance<ResourceFont>()
        assertEquals(
            listOf(
                R.font.rom_rubik_regular to 400, R.font.rom_rubik_medium to 500,
                R.font.rom_rubik_semibold to 600, R.font.rom_rubik_bold to 700,
            ),
            rubikFonts.map { it.resId to it.weight.weight },
        )

        // Verify every bundled static TTF resources open as valid TrueType streams offline.
        for (resId in listOf(
            R.font.rom_literata_regular,
            R.font.rom_literata_medium,
            R.font.rom_literata_semibold,
            R.font.rom_atkinson_hyperlegible_next_regular,
            R.font.rom_atkinson_hyperlegible_next_medium,
            R.font.rom_atkinson_hyperlegible_next_semibold,
            R.font.rom_rubik_regular,
            R.font.rom_rubik_medium,
            R.font.rom_rubik_semibold,
            R.font.rom_rubik_bold,
        )) {
            val header = context.resources.openRawResource(resId).use { input ->
                ByteArray(4).also { check(input.read(it) == 4) }
            }
            assertEquals(listOf<Byte>(0, 1, 0, 0), header.toList())
        }
    }

    @Test
    fun profileSettingsStoreAndReaderPreferencesStaySynchronized() {
        val prefs = context.getSharedPreferences("appearance-sync-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = AppearanceStore(prefs)

        // Profile Settings updates reading style -> Reader reads identical style.
        val profileStyle = AppearanceStyle(
            theme = AppTheme.CREAM,
            font = ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT,
            fontSizeSp = 22,
            lineHeight = ReadingLineHeight.COMPACT,
            margin = ReadingMargin.NARROW,
            wordLimit = 45,
            alignment = TextAlignment.LEFT,
            leftHanded = true,
        )
        store.update(profileStyle)
        assertEquals(profileStyle, AppearancePreferences.read(prefs))
        assertFalse(prefs.getBoolean(ReaderApplication.KEY_DARK_THEME, true))

        // Reader commits updated style synchronously and notifies store -> Profile sees identical style.
        val readerStyle = profileStyle.withTheme(AppTheme.DARK).withFont(ReadingFont.LITERATA)
        AppearancePreferences.write(prefs, readerStyle, synchronous = true)
        store.syncCommitted(readerStyle)
        assertEquals(readerStyle, store.state.value)
        assertEquals(readerStyle, AppearancePreferences.read(prefs))
        assertTrue(prefs.getBoolean(ReaderApplication.KEY_DARK_THEME, false))
    }
}
