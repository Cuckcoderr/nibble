package dev.readonmob.reader.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.readonmob.reader.R

@Composable
internal fun chapterHeaderTitle(chapter: TextChapter?, fallbackIndex: Int = 0): String {
    val number = (chapter?.index ?: fallbackIndex) + 1
    return chapterName(number, stripRedundantChapterPrefix(number, chapter?.title))
}
