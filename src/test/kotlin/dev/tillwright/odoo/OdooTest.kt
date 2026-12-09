package dev.tillwright.odoo

import dev.tillwright.core.Paise
import dev.tillwright.loyalty.RewardLine
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OdooTest {
    private fun line(rupees: String) =
        SaleLine(productId = 7, qty = 1, unitPrice = Paise.ofRupees(rupees), taxIds = listOf(30), totalIncl = Paise.ofRupees(rupees), totalExcl = Paise.ofRupees(rupees))

    @Test
    fun `an order whose payments do not equal its total is never sent`() {
        val order = PaidOrder("u-1", 12, null, listOf(line("100")), emptyList(), listOf(SalePayment(2, Paise.ofRupees("90"), null)))
        assertFailsWith<IllegalStateException> { order.toSyncCall(emptyMap()) }
    }

    @Test
    fun `reward lines go to Odoo as its own web POS sends them`() {
        val reward = RewardLine(rewardId = 1, taxIds = listOf(30), amount = Paise.ofRupees("-50"), pointsCost = 50)
        val order = PaidOrder("u-2", 12, 9, listOf(line("269")), listOf(reward), listOf(SalePayment(2, Paise.ofRupees("219"), "TX1")))
        val call = order.toSyncCall(mapOf(reward to (Paise.ofRupees("-50") to Paise.ofRupees("-47.62"))))
        assertEquals("/json/2/pos.order/sync_from_ui", call.path)
        @Suppress("UNCHECKED_CAST")
        val sent = (call.args["orders"] as List<Map<String, Any?>>).single()
        assertEquals("u-2", sent["uuid"])
        assertEquals(219.0, sent["amount_total"])
        @Suppress("UNCHECKED_CAST")
        val rewardLine = ((sent["lines"] as List<List<Any?>>)[1][2]) as Map<String, Any?>
        assertEquals(true, rewardLine["is_reward_line"])
        assertEquals(-50.0, rewardLine["price_subtotal_incl"])
    }

    @Test
    fun `each Odoo answer has one policy`() {
        assertEquals(ErrorKind.TRANSIENT, ErrorKind.of(429))
        assertEquals(ErrorKind.TRANSIENT, ErrorKind.of(0))
        assertEquals(ErrorKind.AUTH, ErrorKind.of(401))
        assertEquals(ErrorKind.REJECTED, ErrorKind.of(403, "odoo.exceptions.AccessError"))
        assertEquals(ErrorKind.REJECTED, ErrorKind.of(422, "odoo.exceptions.ValidationError"))
        assertEquals(ErrorKind.NO_SESSION, ErrorKind.of(422, "odoo.exceptions.UserError", "No open session for this point of sale"))
        assertEquals(ErrorKind.REJECTED, ErrorKind.of(422, "odoo.exceptions.UserError", "Product not found"))
    }

    @Test
    fun `a paid order waits through any outage and is never dropped`() {
        val box = Outbox(Random(1))
        val order = PaidOrder("u-3", 12, null, listOf(line("40")), emptyList(), listOf(SalePayment(2, Paise.ofRupees("40"), null)))
        box.add(order)
        box.add(order) // the same uuid twice is one order
        assertEquals(1, box.size)
        repeat(20) { box.failed("u-3", ErrorKind.TRANSIENT, now = 0) }
        box.failed("u-3", ErrorKind.REJECTED, now = 0, message = "Odoo refused the total")
        assertTrue(box.blocksSessionClose)
        assertEquals(0, box.due(now = 0).size)
        assertEquals(1, box.due(now = 2 * 60 * 60_000L).size, "a refused order comes back for another try")
        box.sent("u-3")
        assertEquals(0, box.size)
    }
}
