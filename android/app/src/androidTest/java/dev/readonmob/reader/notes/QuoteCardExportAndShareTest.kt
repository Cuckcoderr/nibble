package dev.readonmob.reader.notes

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.readerColorScheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QuoteCardExportAndShareTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: ReaderApplication
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        tempDir = File(app.cacheDir, "quote-test-${UUID.randomUUID()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun exportedPngDimensionsAndPixelsMatchPreviewAcrossFormatsAndTemplates() {
        val quote = "The lantern stayed lit beside the stone pier until morning."
        val title = "Lanterns by the River"
        val author = "A. Storyteller"

        val cases = listOf(
            Triple(QuoteCardFormat.PORTRAIT, QuoteCardTemplate.PAPER, ReaderTokens.KeptLight.backgroundArgb),
            Triple(QuoteCardFormat.SQUARE, QuoteCardTemplate.NIGHT, ReaderTokens.KeptDark.backgroundArgb),
            Triple(QuoteCardFormat.STORY, QuoteCardTemplate.LETTERPRESS, ReaderTokens.KeptSepia.backgroundArgb),
        )

        for ((format, template, expectedBgArgb) in cases) {
            val spec = QuoteCardSpec(
                excerpt = quote,
                bookTitle = title,
                bookAuthor = author,
                format = format,
                template = template,
            )
            val rendered = QuoteCardRenderer.renderBitmap(spec)
            assertTrue("Expected fitted render for $format/$template", rendered is QuoteCardRenderResult.Rendered)
            val previewBitmap = (rendered as QuoteCardRenderResult.Rendered).bitmap

            val outFile = File(tempDir, "${format.id}-${template.id}.png")
            val layout = QuoteCardRenderer.renderToPngFile(spec, outFile)
            assertTrue(outFile.isFile && outFile.length() > 0L)

            val decoded = BitmapFactory.decodeFile(outFile.path)
            assertNotNull(decoded)
            try {
                assertEquals(format.widthPx, decoded.width)
                assertEquals(format.heightPx, decoded.height)
                assertEquals(expectedBgArgb, decoded.getPixel(4, 4))
                assertTrue("Exported PNG pixels must match preview bitmap identically", previewBitmap.sameAs(decoded))
                captureSyntheticExport(outFile)

                // Verify actual non-background ink pixels were drawn in both quote and attribution regions.
                val quoteInkPixels = countNonBackgroundPixels(
                    bitmap = decoded,
                    left = layout.safeLeftPx.toInt(),
                    top = layout.quoteTopPx.toInt(),
                    right = layout.safeRightPx.toInt(),
                    bottom = layout.quoteBottomPx.toInt(),
                    backgroundArgb = expectedBgArgb,
                )
                assertTrue("Quote region must contain painted ink pixels", quoteInkPixels > 100)

                val footerInkPixels = countNonBackgroundPixels(
                    bitmap = decoded,
                    left = layout.safeLeftPx.toInt(),
                    top = layout.titleTopPx.toInt(),
                    right = layout.safeRightPx.toInt(),
                    bottom = (layout.safeBottomPx).toInt(),
                    backgroundArgb = expectedBgArgb,
                )
                assertTrue("Attribution region must contain painted ink pixels", footerInkPixels > 50)
            } finally {
                decoded.recycle()
                previewBitmap.recycle()
            }
        }
    }

    @Test
    fun shareIntentUsesFileProviderGrantMatchesPreviewAndExcludesPrivateNoteSentinel() = runBlocking {
        val privateSentinel = "PRIVATE_SENTINEL_9481_NEVER_SHARE"
        val note = NoteEntity(
            id = "n-1",
            bookId = "a".repeat(64),
            startWord = 10,
            endWordExclusive = 20,
            excerpt = "Only the selected book quotation.",
            body = privateSentinel,
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )

        val spec = QuoteCardDraftState.create(
            excerpt = note.excerpt!!,
            bookTitle = "Harbor Nights",
            bookAuthor = "M. Verne",
            defaultDark = false,
        ).toSpec()

        var launchedChooser: Intent? = null
        val outcome = QuoteCardSharer.exportAndShare(
            context = app,
            spec = spec,
            nowMillis = System.currentTimeMillis(),
            launchChooser = { chooser ->
                launchedChooser = chooser
                true
            },
        )

        assertTrue("Expected ChooserOpened, got $outcome", outcome is QuoteShareOutcome.ChooserOpened)
        val chooser = requireNotNull(launchedChooser)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val target = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)
        assertNotNull(target)
        assertEquals(Intent.ACTION_SEND, target!!.action)
        assertEquals("image/png", target.type)
        assertTrue(
            "Share intent must grant temporary read URI permission",
            (target.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0,
        )

        val uri = IntentCompat.getParcelableExtra(target, Intent.EXTRA_STREAM, Uri::class.java)
        assertNotNull(uri)
        assertEquals("content", uri!!.scheme)
        assertEquals("${app.packageName}.fileprovider", uri.authority)
        assertNotNull("ClipData must carry the granted URI", target.clipData)
        assertEquals(uri, target.clipData?.getItemAt(0)?.uri)
        assertEquals(1, target.clipData?.itemCount)
        assertEquals(0, target.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val shared = checkNotNull(app.contentResolver.openInputStream(uri)).use {
            checkNotNull(BitmapFactory.decodeStream(it))
        }
        val expected = (QuoteCardRenderer.renderBitmap(spec, app) as QuoteCardRenderResult.Rendered).bitmap
        try {
            assertTrue("Chooser must receive the preview made with the excerpt alone", expected.sameAs(shared))
        } finally {
            shared.recycle()
            expected.recycle()
        }

        val plainText = target.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertEquals(spec.formatPlainText(), plainText)
        assertFalse("Private sentinel must never enter share payload", plainText.contains(privateSentinel))

        // Verify unreadable/expired cache cleanup preserves recent file and deletes expired/temp files.
        val shareDir = QuoteCardSharer.shareCacheDir(app)
        val now = System.currentTimeMillis()
        val expiredFile = File(shareDir, "quote-expired-test.png").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            setLastModified(now - QuoteShareCachePolicy.DEFAULT_GRANT_TTL_MILLIS - 60_000L)
        }
        val orphanTemp = File(shareDir, "quote-orphan.png.tmp").apply { writeBytes(byteArrayOf(4, 5)) }
        val freshFile = File(shareDir, "quote-fresh-test.png").apply {
            writeBytes(byteArrayOf(6, 7, 8))
            setLastModified(now - 5_000L)
        }
        try {
            QuoteCardSharer.pruneExpiredCache(app, nowMillis = now)
            assertFalse("Expired cache file must be removed after grant TTL", expiredFile.exists())
            assertFalse("Orphan temp file must be removed", orphanTemp.exists())
            assertTrue("Fresh shared file within grant TTL must remain readable", freshFile.exists())
        } finally {
            expiredFile.delete()
            orphanTemp.delete()
            freshFile.delete()
        }
    }

    @Test
    fun transientHighlightCallbackOpensComposerWithoutNoteAndUnavailableChooserKeepsDraft() {
        var hostRef: QuoteShareHostState? = null
        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    val host = rememberQuoteShareHostState(defaultDark = false)
                    hostRef = host
                    val openQuote: (String, String, String?) -> Unit = host::open
                    dev.readonmob.reader.ActionTextButton(
                        label = "Quote highlight",
                        onClick = { openQuote("Transient highlight excerpt.", "Sea Atlas", "R. Hale") },
                    )
                    QuoteCardComposerOverlay(hostState = host)
                }
            }
        }

        composeRule.onNodeWithText("Quote highlight").performClick()
        composeRule.waitForIdle()
        assertTrue(hostRef?.isOpen == true)
        composeRule.onNodeWithText("Quote picture").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(
            "Transient highlight excerpt. Sea Atlas, R. Hale. Gold on cloth, Terracotta cloth.",
        ).assertIsDisplayed()

        // Unavailable chooser cleans up file and reports accurately without losing the draft.
        val unavailable = runBlocking {
            QuoteCardSharer.exportAndShare(
                context = app,
                spec = hostRef!!.draft!!.toSpec(),
                launchChooser = { false },
            )
        }
        assertEquals(QuoteShareOutcome.NoTargetAvailable, unavailable)
        assertEquals("Transient highlight excerpt.", hostRef?.draft?.draftExcerpt)
    }

    @Test
    fun allThreeApprovedLooksExportPixelIdenticalPngIncludingNoCoverFallback() {
        val quote = "I am no bird; and no net ensnares me"
        val cases = listOf(
            Triple(QuoteCardLook.CLOTH, QuoteCardFormat.PORTRAIT, 0),
            Triple(QuoteCardLook.BOOK, QuoteCardFormat.STORY, 0),
            Triple(QuoteCardLook.BOOK, QuoteCardFormat.SQUARE, 1),
            Triple(QuoteCardLook.MARKED, QuoteCardFormat.SQUARE, 0),
        )
        for ((look, format, swatch) in cases) {
            val spec = QuoteCardSpec(
                excerpt = quote,
                bookTitle = "Jane Eyre",
                bookAuthor = "Charlotte Brontë",
                format = format,
                includeBrandCredit = false,
                look = look,
                swatchIndex = swatch,
                coverFilePath = null, // Exercises cloth hardcover fallback on Beside the book too.
            )
            val rendered = QuoteCardRenderer.renderBitmap(spec, app) as QuoteCardRenderResult.Rendered
            val out = File(tempDir, "${look.id}-${format.id}-$swatch.png")
            QuoteCardRenderer.renderToPngFile(spec, out, app)
            val decoded = BitmapFactory.decodeFile(out.path)
            assertNotNull(decoded)
            try {
                assertEquals(format.widthPx, decoded.width)
                assertEquals(format.heightPx, decoded.height)
                assertTrue("Preview and PNG must match for $look/$format", rendered.bitmap.sameAs(decoded))
            } finally {
                rendered.bitmap.recycle()
                decoded.recycle()
            }
        }
    }

    private fun captureSyntheticExport(file: File) {
        if (InstrumentationRegistry.getArguments().getString("roadmapQuoteReview") != "true") return
        val output = File(checkNotNull(app.getExternalFilesDir(null)), "roadmap-quotes")
        output.mkdirs()
        file.copyTo(File(output, file.name), overwrite = true)
    }

    private fun countNonBackgroundPixels(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        backgroundArgb: Int,
    ): Int {
        val x0 = left.coerceIn(0, bitmap.width - 1)
        val x1 = right.coerceIn(x0, bitmap.width - 1)
        val y0 = top.coerceIn(0, bitmap.height - 1)
        val y1 = bottom.coerceIn(y0, bitmap.height - 1)
        var count = 0
        for (y in y0..y1 step 3) {
            for (x in x0..x1 step 3) {
                if (bitmap.getPixel(x, y) != backgroundArgb) count++
            }
        }
        return count
    }
}
