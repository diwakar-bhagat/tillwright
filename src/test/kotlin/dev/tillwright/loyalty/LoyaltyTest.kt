package dev.tillwright.loyalty

import dev.tillwright.core.Paise
import dev.tillwright.core.sum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LoyaltyTest {
    private val program = Program(
        id = 4, name = "Points", pointsPerRupee = 0.1,
        rewards = listOf(Reward(1, 50, Paise.ofRupees("50")), Reward(2, 100, Paise.ofRupees("100"))),
    )

    @Test
    fun `the points this bill earns count before payment`() {
        // 46 points, a ₹269 bill earns 26: 72 available, so the ₹50 reward fits on this very bill.
        val q = Loyalty.quote(program, balance = 46, billTotal = Paise.ofRupees("269"))
        assertEquals(26, q.earned)
        assertEquals(72, q.available)
        assertEquals(50, q.best?.pointsCost)
    }

    @Test
    fun `the biggest reward that fits is offered, never more than the bill`() {
        assertEquals(100, Loyalty.quote(program, 210, Paise.ofRupees("300")).best?.pointsCost)
        assertEquals(50, Loyalty.quote(program, 210, Paise.ofRupees("80")).best?.pointsCost)
        assertNull(Loyalty.quote(program, 10, Paise.ofRupees("100")).best)
    }

    @Test
    fun `a reward is split across tax groups and adds up to the paisa`() {
        val lines = listOf(
            TaxedAmount(listOf(30), Paise.ofRupees("120.00")), // 5% GST
            TaxedAmount(listOf(31), Paise.ofRupees("60.00")), // 18% GST
            TaxedAmount(listOf(30), Paise.ofRupees("25.00")),
        )
        val parts = Loyalty.rewardLines(Reward(1, 50, Paise.ofRupees("50")), lines)
        assertEquals(2, parts.size)
        assertEquals(Paise.ofRupees("-50"), parts.map { it.amount }.sum())
        assertEquals(50, parts.sumOf { it.pointsCost }, "the cost is booked once")
        assertEquals(Paise(-3537), parts[0].amount, "5,000 x 14,500 / 20,500 = 3,536.6, half up")
    }

    @Test
    fun `Odoo gets the net change, not just the cost`() {
        assertEquals(-24, Loyalty.netChange(earned = 26, spent = 50))
    }
}
