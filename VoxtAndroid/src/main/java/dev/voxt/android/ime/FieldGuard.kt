package dev.voxt.android.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

object FieldGuard {
    @JvmStatic
    fun isPassword(inputType: Int): Boolean {
        val fieldClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (fieldClass) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    @JvmStatic
    fun canRecord(editor: EditorInfo?): Boolean = editor != null && !isPassword(editor.inputType)

    @JvmStatic
    fun canInsert(editor: EditorInfo?, connection: InputConnection?): Boolean =
        editor != null && canInsert(editor.inputType, connection != null)

    @JvmStatic
    fun canInsert(inputType: Int, hasInputConnection: Boolean): Boolean =
        hasInputConnection && inputType != InputType.TYPE_NULL && !isPassword(inputType)
}
