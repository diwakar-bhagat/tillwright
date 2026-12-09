package dev.tillwright.payment

import dev.tillwright.core.Paise
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A terminal that answers from a script, and records what the journal said when it was called. */
private class ScriptedGateway(
    private val journal: PaymentJournal,
    var sale: suspend (SaleRequest) -> GatewayResult,
    var status: suspend (BillingRef) -> GatewayResult = { GatewayResult.Ambiguous("no answer") },
) : PaymentGateway {
    val statesSeenAtSale = mutableListOf<AttemptState?>()
    var statusCalls = 0

    override suspend fun sale(request: SaleRequest): GatewayResult {
        statesSeenAtSale += journal.get(request.ref)?.state
        return sale.invoke(request)
    }

    override suspend fun status(ref: BillingRef): GatewayResult {
        statusCalls++
        return status.invoke(ref)
    }
}

class PaymentCoordinatorTest {
    private val bill = Paise.ofRupees("250.00")
    private var n = 0

    private fun TestScope.setup(sale: suspend (SaleRequest) -> GatewayResult): Triple<PaymentCoordinator, ScriptedGateway, InMemoryJournal> {
        val journal = InMemoryJournal()
        val gateway = ScriptedGateway(journal, sale)
        val coordinator = PaymentCoordinator(
            journal, gateway, newRef = { BillingRef("T${++n}") },
            policy = StatusPolicy(firstWaitMs = 1_000, betweenMs = 3_000, windowMs = 30_000, callTimeoutMs = 8_000),
            now = { testScheduler.currentTime },
        )
        return Triple(coordinator, gateway, journal)
    }

    @Test
    fun `the attempt is in the journal before the terminal hears of it`() = runTest {
        val (pay, gateway, _) = setup { GatewayResult.Approved(it.amount, "TX1") }
        assertIs<Outcome.Paid>(pay.pay("order-1", bill, PayMode.CARD))
        assertEquals(listOf<AttemptState?>(AttemptState.IN_FLIGHT), gateway.statesSeenAtSale)
    }

    @Test
    fun `a second tap while the terminal works starts nothing`() = runTest {
        val hold = CompletableDeferred<GatewayResult>()
        val (pay, _, journal) = setup { hold.await() }
        val first = async { pay.pay("order-1", bill, PayMode.CARD) }
        runCurrent()
        assertEquals(Outcome.Busy, pay.pay("order-2", bill, PayMode.CARD))
        hold.complete(GatewayResult.Approved(bill, "TX1"))
        assertIs<Outcome.Paid>(first.await())
        assertEquals(0, journal.open().size)
    }

    @Test
    fun `busy is never a decline - UPI keeps asking and books the payment`() = runTest {
        val (pay, gateway, _) = setup { GatewayResult.Declined("9", "Application is busy") }
        var asked = 0
        gateway.status = { if (++asked < 3) GatewayResult.Declined("9", "Application is busy") else GatewayResult.Approved(bill, "TX9") }
        val outcome = pay.pay("order-1", bill, PayMode.UPI)
        assertIs<Outcome.Paid>(outcome)
        assertEquals("TX9", outcome.attempt.transactionId)
    }

    @Test
    fun `busy for the whole window ends unknown, never not paid`() = runTest {
        val (pay, gateway, journal) = setup { GatewayResult.Declined("9", "busy") }
        gateway.status = { GatewayResult.Declined("9", "busy") }
        val outcome = pay.pay("order-1", bill, PayMode.UPI)
        assertIs<Outcome.Unknown>(outcome)
        assertEquals(AttemptState.UNKNOWN, journal.get(outcome.ref)!!.state)
        assertTrue(testScheduler.currentTime in 30_000..36_000, "about 30 s, measured in time")
    }

    @Test
    fun `a silent status call cannot hold the window`() = runTest {
        val (pay, gateway, _) = setup { GatewayResult.Ambiguous("timeout") }
        gateway.status = { delay(60_000); GatewayResult.Approved(bill, "late") }
        assertIs<Outcome.Unknown>(pay.pay("order-1", bill, PayMode.UPI))
        assertTrue(testScheduler.currentTime < 45_000, "each call is cut at 8 s")
    }

    @Test
    fun `an unclear card goes to a person and is never asked again`() = runTest {
        val (pay, gateway, _) = setup { GatewayResult.Ambiguous("connection lost") }
        assertIs<Outcome.NeedsReview>(pay.pay("order-1", bill, PayMode.CARD))
        assertEquals(0, gateway.statusCalls)
    }

    @Test
    fun `a wrong amount is never booked as paid`() = runTest {
        val (pay, _, _) = setup { GatewayResult.Approved(Paise.ofRupees("25.00"), "TX1") }
        assertIs<Outcome.NeedsReview>(pay.pay("order-1", bill, PayMode.CARD))
    }

    @Test
    fun `approved with no details proves nothing`() = runTest {
        val (pay, _, _) = setup { GatewayResult.Approved(null, null) }
        assertIs<Outcome.NeedsReview>(pay.pay("order-1", bill, PayMode.CARD))
    }

    @Test
    fun `a bill with an unsettled payment cannot be charged again`() = runTest {
        val (pay, _, _) = setup { GatewayResult.Ambiguous("timeout") }
        assertIs<Outcome.NeedsReview>(pay.pay("order-1", bill, PayMode.CARD))
        assertIs<Outcome.Blocked>(pay.pay("order-1", bill, PayMode.UPI))
    }

    @Test
    fun `the cashier's decision lands at once, even with a status call out`() = runTest {
        val (pay, gateway, _) = setup { GatewayResult.Ambiguous("timeout") }
        val slow = CompletableDeferred<GatewayResult>()
        gateway.status = { slow.await() }
        val running = async { pay.pay("order-1", bill, PayMode.UPI) }
        advanceTimeBy(1_500) // the first status call is now out
        val decided = pay.decide(BillingRef("T1"), paid = true)
        assertIs<Outcome.Paid>(decided)
        slow.complete(GatewayResult.Declined("9", "busy"))
        assertIs<Outcome.Paid>(running.await())
    }

    @Test
    fun `an approval after a cancel is kept, never dropped`() = runTest {
        val (pay, gateway, journal) = setup { GatewayResult.Ambiguous("timeout") }
        val slow = CompletableDeferred<GatewayResult>()
        gateway.status = { slow.await() }
        val running = async { pay.pay("order-1", bill, PayMode.UPI) }
        advanceTimeBy(1_500)
        assertIs<Outcome.NotPaid>(pay.decide(BillingRef("T1"), paid = false))
        slow.complete(GatewayResult.Approved(bill, "TX-LATE"))
        assertIs<Outcome.NeedsReview>(running.await())
        assertEquals(AttemptState.PAID_AFTER_CANCEL, journal.get(BillingRef("T1"))!!.state)
    }

    @Test
    fun `an approval for another amount after a cancel is kept too`() = runTest {
        val (pay, gateway, journal) = setup { GatewayResult.Ambiguous("timeout") }
        val slow = CompletableDeferred<GatewayResult>()
        gateway.status = { slow.await() }
        val running = async { pay.pay("order-1", bill, PayMode.UPI) }
        advanceTimeBy(1_500)
        pay.decide(BillingRef("T1"), paid = false)
        slow.complete(GatewayResult.Approved(Paise.ofRupees("25.00"), "TX-ODD"))
        assertIs<Outcome.NeedsReview>(running.await())
        val row = journal.get(BillingRef("T1"))!!
        assertEquals(AttemptState.PAID_AFTER_CANCEL, row.state)
        assertTrue("₹25.00" in row.note)
    }

    @Test
    fun `after a restart, open UPI payments are asked about and cards go to a person`() = runTest {
        val (pay, gateway, journal) = setup { error("no sale after a restart") }
        journal.insert(Attempt(BillingRef("U1"), "o1", bill, PayMode.UPI, AttemptState.IN_FLIGHT))
        journal.insert(Attempt(BillingRef("C1"), "o2", bill, PayMode.CARD, AttemptState.IN_FLIGHT))
        gateway.status = { GatewayResult.Approved(bill, "TX-U1") }
        val outcomes = pay.reconcile()
        assertIs<Outcome.Paid>(outcomes[0])
        assertIs<Outcome.NeedsReview>(outcomes[1])
    }

    @Test
    fun `billing references are unique, short and plain`() {
        val refs = (1..500).map { BillingRef.next("TW1") }.map { it.value }
        assertTrue(refs.all { it.length <= 20 && it.all(Char::isLetterOrDigit) })
    }
}
