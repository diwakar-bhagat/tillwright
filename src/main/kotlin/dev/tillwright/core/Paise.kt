package dev.tillwright.core

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Money, in the smallest unit (paise for INR), as a whole number.
 *
 * Never Double or Float: 0.1 + 0.2 is not 0.3 in binary floating point, and a till that is off by a
 * paisa on one bill in ten thousand is still wrong. Odoo's JSON answers carry floats, so they are
 * converted once, at the boundary, through their decimal text and rounded half up.
 */
@JvmInline
value class Paise(val value: Long) : Comparable<Paise> {
    operator fun plus(other: Paise) = Paise(Math.addExact(value, other.value))
    operator fun minus(other: Paise) = Paise(Math.subtractExact(value, other.value))
    operator fun times(qty: Int) = Paise(Math.multiplyExact(value, qty.toLong()))
    operator fun unaryMinus() = Paise(-value)
    override fun compareTo(other: Paise) = value.compareTo(other.value)

    val isZero get() = value == 0L

    override fun toString(): String {
        val sign = if (value < 0) "-" else ""
        val abs = Math.abs(value)
        return "$sign₹${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
    }

    companion object {
        val ZERO = Paise(0)

        /** "199.5" -> 19950. Half up, as Odoo rounds INR. */
        fun ofRupees(text: String): Paise =
            Paise(BigDecimal(text).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact())

        /** The one place a float from Odoo becomes money: through its shortest decimal text. */
        fun fromOdoo(amount: Double): Paise = ofRupees(amount.toBigDecimal().toPlainString())
    }
}

fun Iterable<Paise>.sum(): Paise = fold(Paise.ZERO) { a, b -> a + b }
