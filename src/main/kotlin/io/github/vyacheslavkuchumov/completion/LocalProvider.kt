package io.github.vyacheslavkuchumov.completion

import com.intellij.codeInsight.inline.completion.InlineCompletionEvent
import com.intellij.codeInsight.inline.completion.InlineCompletionProvider
import com.intellij.codeInsight.inline.completion.InlineCompletionProviderID
import com.intellij.codeInsight.inline.completion.InlineCompletionRequest
import com.intellij.codeInsight.inline.completion.elements.InlineCompletionElement
import com.intellij.codeInsight.inline.completion.elements.InlineCompletionGrayTextElement
import com.intellij.codeInsight.inline.completion.suggestion.InlineCompletionSingleSuggestion
import com.intellij.codeInsight.inline.completion.suggestion.InlineCompletionSuggestion
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf

private val enabledKey = Key.create<Boolean>("vyachik.localCompletion.enabled")

private fun Project?.localCompletionEnabled(): Boolean =
    this != null && !isDisposed && getUserData(enabledKey) == true

class ToggleLocalCompletion : ToggleAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
    override fun isSelected(e: AnActionEvent): Boolean = e.project.localCompletionEnabled()
    override fun setSelected(e: AnActionEvent, state: Boolean) {
        e.project?.putUserData(enabledKey, state)
    }
}

class LocalProvider : InlineCompletionProvider {
    override val id = InlineCompletionProviderID("vyachik-local-completion")
    private val client by lazy { LocalCompletionClient() }

    override fun isEnabled(event: InlineCompletionEvent): Boolean =
        event is InlineCompletionEvent.DocumentChange && event.editor.project.localCompletionEnabled()

    override suspend fun getSuggestion(request: InlineCompletionRequest): InlineCompletionSuggestion {
        delay(300)
        val project = request.editor.project
        if (!project.localCompletionEnabled()) return InlineCompletionSuggestion.Empty

        val snapshot = readAction {
            if (request.editor.isDisposed || !request.file.isPhysical) return@readAction null
            val doc = request.document
            val caret = request.endOffset
            if (caret != request.editor.caretModel.offset) return@readAction null
            val prompt = fimPrompt(doc.immutableCharSequence, caret) ?: return@readAction null
            doc.modificationStamp to prompt
        } ?: return InlineCompletionSuggestion.Empty

        val text = client.complete(snapshot.second) ?: return InlineCompletionSuggestion.Empty
        val stillCurrent = readAction {
            project.localCompletionEnabled() && !request.editor.isDisposed &&
                request.document.modificationStamp == snapshot.first &&
                request.editor.caretModel.offset == request.endOffset
        }
        if (!stillCurrent) return InlineCompletionSuggestion.Empty
        return InlineCompletionSingleSuggestion.build(
            elements = flowOf<InlineCompletionElement>(InlineCompletionGrayTextElement(text))
        )
    }
}
