package dev.readonmob.reader.backup

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.edit
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Makes sure that only a whole file stays behind as a copy. If the chosen file already holds an older copy, that copy is
 * set aside on the phone first. A save that does not end puts it back, or else removes the unfinished file. The place of
 * the file is noted until it is whole, so the next start can do the same if Android closed the app during a save.
 */
internal class UnfinishedSave(private val context: Context, private val preferences: SharedPreferences) {
    private data class Slot(val key: String, val older: File, val part: File)

    /** The older copy. Android does not empty this folder by itself, unlike the cache. */
    private val primary get() = Slot(KEY, File(context.noBackupFilesDir, "older-backup"), File(context.noBackupFilesDir, "older-backup.part"))
    private val secondary get() = Slot(KEY_SECOND, File(context.noBackupFilesDir, "older-backup-next"), File(context.noBackupFilesDir, "older-backup-next.part"))
    private val slots get() = listOf(primary, secondary)

    suspend fun <T> writeWhole(target: Uri, write: suspend (OutputStream) -> T): T {
        remove()
        val uriText = target.toString()
        val existing = slots.firstOrNull { preferences.getString(it.key, null) == uriText && it.older.exists() }
        val slot = existing
            ?: slots.firstOrNull { !preferences.contains(it.key) }
            // This file was never touched, so the reader must not be told to delete it.
            ?: throw BackupNotSavedException(fileRemoved = true, IOException("Unfinished older backup copies are still waiting."))
        val keepExistingOlder = existing != null
        if (!keepExistingOlder) {
            forgetOlder(slot)
            // If this fails, the chosen file is not touched yet.
            keepOlder(target, slot)
        }
        takePermission(target)
        // Noted before the file is opened, because opening it already empties it.
        preferences.edit(commit = true) { putString(slot.key, uriText) }
        val stream = try {
            openEmpty(target) ?: throw IOException("Couldn't open the backup destination.")
        } catch (error: Exception) {
            // A file that never opened keeps what it had. A stranded older copy stays for the next start.
            if (!keepExistingOlder) {
                preferences.edit(commit = true) { remove(slot.key) }
                forgetOlder(slot)
                releasePermission(target)
            }
            throw error
        }
        try {
            return stream.use { write(it) }.also {
                preferences.edit(commit = true) { remove(slot.key) }
                forgetOlder(slot)
                releasePermission(target)
            }
        } catch (error: Exception) {
            val removed = withContext(NonCancellable) { removeSlot(slot) }
            throw if (error is CancellationException) error else BackupNotSavedException(removed != false, error)
        }
    }

    /**
     * Ends any save that never ended: puts the older copy back, or removes the unfinished file. Null if there is no such
     * save, and false if any file could not be restored or removed.
     */
    suspend fun remove(): Boolean? = withContext(Dispatchers.IO) {
        var anyPending = false
        var allResolved = true
        for (slot in slots) {
            val result = removeSlot(slot) ?: continue
            anyPending = true
            if (!result) allResolved = false
        }
        if (!anyPending) null else allResolved
    }

    private fun removeSlot(slot: Slot): Boolean? {
        val target = preferences.getString(slot.key, null)?.let(Uri::parse)
        if (target == null) {
            forgetOlder(slot)
            return null
        }
        if (slot.older.exists()) {
            // If putting the older copy back fails, keep it and the note so the next start tries again.
            if (!putOlderBack(target, slot.older)) return false
            preferences.edit(commit = true) { remove(slot.key) }
            forgetOlder(slot)
            releasePermission(target)
            return true
        }
        val removed = delete(target)
        // The note goes last. If Android closes the app before this, the next start still has the older copy to put back.
        preferences.edit(commit = true) { remove(slot.key) }
        forgetOlder(slot)
        releasePermission(target)
        return removed
    }

    private fun keepOlder(target: Uri, slot: Slot) {
        val input = try { context.contentResolver.openInputStream(target) } catch (_: Exception) { null } ?: return
        try {
            input.use { source ->
                // A new file, or an app that only takes writing, gives no first byte and has nothing to keep.
                val first = try { source.read() } catch (_: IOException) { -1 }
                if (first < 0) return
                slot.part.outputStream().use { part ->
                    part.write(first)
                    source.copyTo(part)
                }
            }
            if (!slot.part.renameTo(slot.older)) throw IOException("Couldn't keep the older copy.")
        } finally {
            slot.part.delete()
        }
    }

    private fun putOlderBack(target: Uri, olderFile: File): Boolean = olderFile.exists() && runCatching {
        checkNotNull(openEmpty(target)).use { output -> olderFile.inputStream().use { it.copyTo(output) } }
    }.isSuccess

    private fun delete(target: Uri): Boolean {
        val removed = runCatching { DocumentsContract.deleteDocument(context.contentResolver, target) }.getOrDefault(false)
        // An empty file cannot pass for a copy.
        if (!removed) runCatching { openEmpty(target)?.close() }
        return removed
    }

    private fun takePermission(target: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                target,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    private fun releasePermission(target: Uri) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                target,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    private fun forgetOlder(slot: Slot) {
        slot.older.delete()
        slot.part.delete()
    }

    /** Opens the file without its old content. Since Android 10, "w" alone can leave the end of a longer file behind. */
    private fun openEmpty(target: Uri): OutputStream? {
        val resolver = context.contentResolver
        // Some apps know only "w".
        val stream = try { resolver.openOutputStream(target, "wt") } catch (_: Exception) { resolver.openOutputStream(target, "w") }
        // A pipe cannot be shortened and has no old content.
        runCatching { (stream as? FileOutputStream)?.channel?.truncate(0) }
        return stream
    }

    private companion object {
        const val KEY = "unfinishedBackupSave"
        const val KEY_SECOND = "unfinishedBackupSaveNext"
    }
}
