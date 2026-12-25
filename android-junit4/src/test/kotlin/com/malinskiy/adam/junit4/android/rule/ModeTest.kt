package com.malinskiy.adam.junit4.android.rule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.AssumptionViolatedException
import org.junit.Test

class ModeTest {
    @Test
    fun testMissingArguments() {
        Mode.SKIP.missingArguments("skip")
        val assumption = assertThrows(AssumptionViolatedException::class.java) {
            Mode.ASSUME.missingArguments("assume")
        }
        assertEquals("assume", assumption.message)
        val failure = assertThrows(AssertionError::class.java) { Mode.ASSERT.missingArguments("assert") }
        assertEquals("assert", failure.message)
    }
}
