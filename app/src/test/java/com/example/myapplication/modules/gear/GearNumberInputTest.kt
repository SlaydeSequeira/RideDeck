package com.example.myapplication.modules.gear

import com.example.myapplication.core.parseDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Weights as the rider types them, on whatever keyboard the phone has. */
class GearNumberInputTest {

    @Test
    fun plainDigits() {
        assertEquals(80.0, parseDecimal(" 80 ")!!, 0.0)
        assertEquals(72.5, parseDecimal("72,5")!!, 0.0)
    }

    /** Persian and Arabic keyboards type their own digits on the number pad. */
    @Test
    fun theLanguagesOwnDigits() {
        assertEquals(80.0, parseDecimal("۸۰")!!, 0.0) // Persian
        assertEquals(80.0, parseDecimal("٨٠")!!, 0.0) // Arabic
        assertEquals(72.5, parseDecimal("٧٢٫٥")!!, 0.0) // with the Arabic decimal sign
    }

    @Test
    fun notANumber() {
        assertNull(parseDecimal(""))
        assertNull(parseDecimal("abc"))
    }
}
