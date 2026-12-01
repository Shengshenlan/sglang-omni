package dev.voxt.android.app

import dev.voxt.android.llm.ResultCardAction
import dev.voxt.android.llm.ResultCardState

/** Selection coordinates and editor generation prevent overwriting another occurrence of the same text. */
data class EditorSelection(val generation: Long, val start: Int, val end: Int, val text: String?)

interface ResultEditor {
    fun replace(text: String): Boolean
    fun append(text: String, position: Int): Boolean
    fun copy(text: String)
    fun followUp()
}

object ResultCardDelivery {
    @JvmStatic
    fun apply(card: ResultCardState, action: ResultCardAction, expected: EditorSelection,
              current: EditorSelection, editor: ResultEditor): Boolean {
        if (action !in card.actions) return false
        if (action == ResultCardAction.COPY) { editor.copy(card.text); return true }
        if (expected != current || expected.start < 0 || expected.end < 0) return false
        if (expected.start != expected.end && expected.text == null) return false
        return when (action) {
            ResultCardAction.REPLACE -> expected.text == card.originalSelection && editor.replace(card.text)
            ResultCardAction.APPEND -> editor.append(card.text, maxOf(current.start, current.end))
            ResultCardAction.FOLLOW_UP -> { editor.followUp(); true }
            ResultCardAction.COPY -> false
        }
    }
}
