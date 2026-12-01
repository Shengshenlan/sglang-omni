package dev.voxt.android.ime

import android.text.InputType
import org.junit.Assert.*
import org.junit.Test

class FieldGuardTest {
    @Test
    fun allPasswordVariationsStayProtectedWithUnrelatedFlags() {
        val passwordTypes = intArrayOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        )
        for (inputType in passwordTypes) {
            assertTrue(FieldGuard.isPassword(inputType))
            assertTrue(FieldGuard.isPassword(inputType or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
            assertTrue(FieldGuard.isPassword(inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        }
    }

    @Test
    fun variationBitsAreInterpretedWithinTheirInputClass() {
        for (inputType in intArrayOf(
            InputType.TYPE_CLASS_TEXT,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
            InputType.TYPE_CLASS_PHONE,
            InputType.TYPE_NULL,
        )) assertFalse("Unexpected password classification: $inputType", FieldGuard.isPassword(inputType))
        assertFalse(FieldGuard.canRecord(null))
        assertFalse(FieldGuard.canInsert(null, null))
        assertFalse(FieldGuard.canInsert(InputType.TYPE_CLASS_TEXT, false))
        assertTrue(FieldGuard.canInsert(InputType.TYPE_CLASS_TEXT, true))
        assertFalse(FieldGuard.canInsert(InputType.TYPE_NULL, true))
        assertFalse(FieldGuard.canInsert(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, true))
    }
}
