package dev.readonmob.reader.notes

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dev.readonmob.reader.R
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class QuoteCachedFileEntry(
    val name: String,
    val lastModifiedMillis: Long,
    val isTemp: Boolean,
)

/**
 * Pure Kotlin cache retention policy for shared quote PNGs.
 *
 * Preserves recent files while Android URI grants may still be read by receiving apps, removes
 * expired files once the grant window has elapsed, bounds retained count, and purges `.tmp` files.
 */
internal object QuoteShareCachePolicy {
    const val DEFAULT_GRANT_TTL_MILLIS: Long = 15L * 60L * 1000L
    const val DEFAULT_MAX_RETAINED_FILES: Int = 8

    fun selectFilesToDelete(
        entries: List<QuoteCachedFileEntry>,
        nowMillis: Long,
        grantTtlMillis: Long = DEFAULT_GRANT_TTL_MILLIS,
        maxRetainedFiles: Int = DEFAULT_MAX_RETAINED_FILES,
    ): Set<String> {
        val toDelete = HashSet<String>()
        val liveGrants = ArrayList<QuoteCachedFileEntry>()
        for (entry in entries) {
            if (entry.isTemp) {
                toDelete.add(entry.name)
            } else if (nowMillis - entry.lastModifiedMillis >= grantTtlMillis) {
                toDelete.add(entry.name)
            } else {
                liveGrants.add(entry)
            }
        }
        val keepCount = maxRetainedFiles.coerceAtLeast(1)
        if (liveGrants.size > keepCount) {
            liveGrants
                .sortedByDescending { it.lastModifiedMillis }
                .drop(keepCount)
                .forEach { toDelete.add(it.name) }
        }
        return toDelete
    }
}

/**
 * Exports measured quote card PNGs into the FileProvider cache directory, manages grant-expiry
 * cleanup, and opens the Android share sheet with temporary read access to that single image only.
 */
internal object QuoteCardSharer {
    private const val SHARED_QUOTES_DIR = "shared-quotes"

    fun shareCacheDir(context: Context): File = File(context.cacheDir, SHARED_QUOTES_DIR)

    fun pruneExpiredCache(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
        grantTtlMillis: Long = QuoteShareCachePolicy.DEFAULT_GRANT_TTL_MILLIS,
        maxRetainedFiles: Int = QuoteShareCachePolicy.DEFAULT_MAX_RETAINED_FILES,
    ) {
        val dir = shareCacheDir(context)
        val files = dir.listFiles().orEmpty()
        if (files.isEmpty()) return
        val entries = files.map { file ->
            QuoteCachedFileEntry(
                name = file.name,
                lastModifiedMillis = file.lastModified(),
                isTemp = file.name.endsWith(".tmp"),
            )
        }
        val toDelete = QuoteShareCachePolicy.selectFilesToDelete(
            entries = entries,
            nowMillis = nowMillis,
            grantTtlMillis = grantTtlMillis,
            maxRetainedFiles = maxRetainedFiles,
        )
        files.forEach { file ->
            if (file.name in toDelete) {
                file.delete()
            }
        }
    }

    fun buildShareChooserIntent(
        context: Context,
        file: File,
        spec: QuoteCardSpec,
    ): Intent {
        val clean = spec.normalized()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, clean.formatPlainText())
            clipData = ClipData.newRawUri(clean.bookTitle.ifEmpty { context.getString(R.string.notes_share_quote) }, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, context.getString(R.string.notes_share_quote)).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    suspend fun exportAndShare(
        context: Context,
        spec: QuoteCardSpec,
        nowMillis: Long = System.currentTimeMillis(),
        launchChooser: (Intent) -> Boolean = { chooser ->
            try {
                context.startActivity(chooser)
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        },
    ): QuoteShareOutcome {
        val clean = spec.normalized()
        var outputFile: File? = null
        var chooserOpened = false
        return try {
            val file = withContext(Dispatchers.IO) {
                ensureActive()
                pruneExpiredCache(context, nowMillis = nowMillis)
                val target = File(shareCacheDir(context), "quote-${UUID.randomUUID()}.png")
                outputFile = target
                QuoteCardRenderer.renderToPngFile(clean, target, context)
                ensureActive()
                target
            }
            val chooser = buildShareChooserIntent(context, file, clean)
            val launched = withContext(Dispatchers.Main.immediate) {
                ensureActive()
                launchChooser(chooser).also { chooserOpened = it }
            }
            if (launched) {
                QuoteShareOutcome.ChooserOpened(clean.formatPlainText())
            } else {
                QuoteShareOutcome.NoTargetAvailable
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            QuoteShareOutcome.Error(error.message ?: "Export failed")
        } finally {
            // A receiving app may still be reading after the composer is dismissed.
            if (!chooserOpened) withContext(NonCancellable + Dispatchers.IO) { outputFile?.delete() }
        }
    }
}
