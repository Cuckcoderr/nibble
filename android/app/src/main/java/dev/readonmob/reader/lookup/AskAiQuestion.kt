package dev.readonmob.reader.lookup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The words that wait for an app, and the reader's saved app. */
internal class AskAiQuestion(
    private val askAi: AskAiHandoff,
    text: String? = null,
    unavailable: Boolean = false,
) {
    var text by mutableStateOf(text)
        private set
    var unavailable by mutableStateOf(unavailable)
        private set
    var savedTarget by mutableStateOf(askAi.savedTarget())
        private set
    /** Counts the apps that did not open, so that the list is read again after each. */
    var failedOpens by mutableIntStateOf(0)
        private set

    fun availableTargets(): List<AiTarget> = askAi.availableTargets()

    /** Sends the words to the saved app. Without one that opens, the reader is asked for an app. */
    fun ask(words: String) {
        val target = askAi.savedTarget()
        if (target != null && askAi.launch(target, words)) {
            savedTarget = target
        } else {
            unavailable = target != null
            text = words
        }
    }

    /** Only an app that opens is saved and ends the question. */
    fun choose(target: AiTarget) {
        val words = text ?: return
        if (askAi.launch(target, words)) {
            save(target)
            dismiss()
        } else {
            unavailable = true
            failedOpens++
        }
    }

    fun dismiss() {
        text = null
        unavailable = false
    }

    fun save(target: AiTarget) {
        askAi.saveTarget(target)
        savedTarget = target
    }

    fun forgetSaved() {
        askAi.clearTarget()
        savedTarget = null
    }

    fun readSaved() {
        savedTarget = askAi.savedTarget()
    }

    companion object {
        fun saver(askAi: AskAiHandoff): Saver<AskAiQuestion, Any> = listSaver<AskAiQuestion, Any?>(
            save = { listOf(it.text, it.unavailable) },
            restore = { AskAiQuestion(askAi, it[0] as String?, it[1] as Boolean) },
        )
    }
}

@Composable
internal fun rememberAskAiQuestion(askAi: AskAiHandoff): AskAiQuestion =
    rememberSaveable(saver = AskAiQuestion.saver(askAi)) { AskAiQuestion(askAi) }

/** The apps that take text, read away from the main thread. Null until they are known for the first time. */
@Composable
internal fun rememberAiTargets(askAi: AskAiHandoff): List<AiTarget>? =
    produceState(askAi.lastTargets, askAi) { value = withContext(Dispatchers.IO) { askAi.availableTargets() } }.value

/** The window that asks for an app, while words wait for one. */
@Composable
internal fun AskAiQuestionDialog(question: AskAiQuestion) {
    val text = question.text ?: return
    ChooseAiTargetDialog(
        targets = remember(text, question.failedOpens) { question.availableTargets() },
        unavailableMessage = question.unavailable,
        onSelect = question::choose,
        onDismiss = question::dismiss,
    )
}
