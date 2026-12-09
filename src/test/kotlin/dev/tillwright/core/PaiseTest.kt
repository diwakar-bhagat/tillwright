package dev.tillwright.core

import kotlin.test.Test
import kotlin.test.assertEquals

class PaiseTest {
    @Test
    fun `floats from Odoo become exact paise`() {
        assertEquals(Paise(30), Paise.fromOdoo(0.1 + 0.2))
        assertEquals(Paise(19950), Paise.ofRupees("199.5"))
        assertEquals(Paise(1), Paise.ofRupees("0.005"), "half up, as Odoo rounds INR")
    }

    @Test
    fun `money prints as the till prints it`() {
        assertEquals("₹1234.05", Paise(123405).toString())
        assertEquals("-₹50.00", (-Paise(5000)).toString())
    }
}
