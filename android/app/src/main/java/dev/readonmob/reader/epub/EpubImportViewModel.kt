package dev.readonmob.reader.epub

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.readonmob.reader.ReaderApplication
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal class EpubImportViewModel(application: Application) : AndroidViewModel(application) {
    private val importer = (application as ReaderApplication).epubImporter
    private val controller = EpubImportController(
        scope = viewModelScope,
        runImport = importer::importBook,
    )
    val state: StateFlow<EpubImportState> = controller.state

    init {
        viewModelScope.launch {
            runCatching { importer.pruneOrphanedEditions() }
        }
    }

    fun importBook(uri: Uri) = controller.importBook(uri)

    fun cancel() = controller.cancel()

    fun dismiss() = controller.dismiss()
}
