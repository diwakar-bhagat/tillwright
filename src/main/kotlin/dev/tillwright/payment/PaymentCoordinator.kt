package dev.tillwright.payment

import dev.tillwright.core.Paise
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** How long the till keeps asking about a UPI payment the terminal has not answered, measured in time, not tries. */
data class StatusPolicy(
    val firstWaitMs: Long = 1_000,
    val betweenMs: Long = 3_000,
    /** The whole window. After it the payment waits on the yellow bar for a person; it never ends by itself. */
    val windowMs: Long = 30_000,
    /** One status call may not eat the window: a terminal that goes quiet must not hold the cashier for 45 s. */
    val callTimeoutMs: Long = 8_000,
)

sealed interface Outcome {
    data class Paid(val attempt: Attempt) : Outcome
    data class NotPaid(val reason: String) : Outcome
    /** UPI with no answer yet: shown on a bar with Force done and Cancel. */
    data class Unknown(val ref: BillingRef) : Outcome
    /** Card with no clear answer: never retried automatically, a person decides. */
    data class NeedsReview(val ref: BillingRef, val why: String) : Outcome
    /** The terminal is already working on a payment: nothing was started. */
    data object Busy : Outcome
    /** This bill has a payment nobody has settled yet: charging again could take the money twice. */
    data class Blocked(val reason: String) : Outcome
}

/**
 * The payment state machine. The rules it keeps, each one learned the expensive way:
 * 1. One payment in flight per device ([saleSlot]); a second tap gets [Outcome.Busy], never a queued charge.
 * 2. Persist before acting: the attempt is in the journal (STARTING) before the terminal hears of it.
 * 3. Never replay after an unclear answer: UPI is asked about (same reference); a card goes to a person.
 * 4. "Busy" and "approved with no details" are unclear, never declined or paid ([TerminalAnswers]).
 * 5. The charged amount must equal the bill: anything else goes to a person.
 * 6. A person's decision lands at once. It does not wait for a status call in flight, and a later
 *    approval after a Cancel is kept as [AttemptState.PAID_AFTER_CANCEL], never dropped.
 */
class PaymentCoordinator(
    private val journal: PaymentJournal,
    private val gateway: PaymentGateway,
    private val newRef: () -> BillingRef,
    private val policy: StatusPolicy = StatusPolicy(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val saleSlot = Mutex()
    private val wakers = ConcurrentHashMap<BillingRef, CompletableDeferred<Unit>>()

    suspend fun pay(orderId: String, amount: Paise, mode: PayMode): Outcome {
        require(amount > Paise.ZERO) { "nothing to charge" }
        if (journal.open().any { it.orderId == orderId }) return Outcome.Blocked("a payment for this bill is not settled yet")
        if (!saleSlot.tryLock()) return Outcome.Busy
        try {
            val ref = newRef()
            journal.insert(Attempt(ref, orderId, amount, mode, AttemptState.STARTING))
            journal.transition(ref, AttemptState.IN_FLIGHT)
            val answer = TerminalAnswers.read(gateway.sale(SaleRequest(ref, amount, mode)))
            return settle(ref, answer)
        } finally {
            saleSlot.unlock()
        }
    }

    /** The cashier's Force done ([paid] = true) or Cancel. Never waits for the terminal. */
    suspend fun decide(ref: BillingRef, paid: Boolean): Outcome {
        val to = if (paid) AttemptState.RESOLVED_PAID else AttemptState.RESOLVED_NOT_PAID
        journal.transition(ref, to, note = "decided by the cashier")
        wakers.remove(ref)?.complete(Unit)
        return outcomeOf(journal.get(ref) ?: error("unknown payment $ref"))
    }

    /** After a restart: ask about every UPI the journal still has open; send open cards to a person. */
    suspend fun reconcile(): List<Outcome> = journal.open().map { a ->
        when (a.mode) {
            PayMode.UPI -> statusLoop(a.ref)
            PayMode.CARD -> {
                journal.transition(a.ref, AttemptState.NEEDS_REVIEW, "open after a restart")
                outcomeOf(journal.get(a.ref)!!)
            }
        }
    }

    private suspend fun settle(ref: BillingRef, answer: GatewayResult): Outcome {
        val attempt = journal.get(ref)!!
        return when (answer) {
            is GatewayResult.Approved -> approved(attempt, answer)
            is GatewayResult.Declined -> {
                journal.transition(ref, AttemptState.DECLINED, "declined ${answer.code.orEmpty()} ${answer.message.orEmpty()}".trim())
                outcomeOf(journal.get(ref)!!)
            }
            is GatewayResult.Rejected -> {
                journal.transition(ref, AttemptState.DECLINED, "not started: ${answer.reason}")
                outcomeOf(journal.get(ref)!!)
            }
            is GatewayResult.Ambiguous -> when (attempt.mode) {
                PayMode.UPI -> statusLoop(ref)
                PayMode.CARD -> {
                    journal.transition(ref, AttemptState.NEEDS_REVIEW, answer.reason)
                    outcomeOf(journal.get(ref)!!)
                }
            }
        }
    }

    private suspend fun approved(attempt: Attempt, answer: GatewayResult.Approved): Outcome {
        val ref = attempt.ref
        when {
            // The cashier cancelled, then the terminal approved: whatever the amount, money may have moved. Keep it.
            attempt.state == AttemptState.RESOLVED_NOT_PAID -> {
                val took = if (answer.amount == attempt.amount) "" else ", terminal took ${answer.amount ?: "an unknown amount"}"
                journal.transition(ref, AttemptState.PAID_AFTER_CANCEL, "approved after the cashier cancelled$took", answer.transactionId)
            }
            attempt.state.final -> Unit // already settled (e.g. Force done): nothing changes
            answer.amount == null -> return settle(ref, GatewayResult.Ambiguous("approved without an amount"))
            answer.amount != attempt.amount ->
                journal.transition(ref, AttemptState.NEEDS_REVIEW, "terminal took ${answer.amount}, bill is ${attempt.amount}")
            else -> journal.transition(ref, AttemptState.SUCCESS, "approved", answer.transactionId)
        }
        return outcomeOf(journal.get(ref)!!)
    }

    /** Ask the terminal about [ref] until it answers, a person decides, or the window closes. */
    private suspend fun statusLoop(ref: BillingRef): Outcome {
        val deadline = now() + policy.windowMs
        var wait = policy.firstWaitMs
        while (true) {
            if (pause(ref, wait)) return outcomeOf(journal.get(ref)!!) // a person decided
            val answer = withTimeoutOrNull(policy.callTimeoutMs) { gateway.status(ref) }
                ?.let(TerminalAnswers::read)
                ?: GatewayResult.Ambiguous("no answer in ${policy.callTimeoutMs} ms")
            val current = journal.get(ref)!!
            if (current.state.final) {
                // Decided while the call was out. An approval after a Cancel still matters, whatever its amount.
                if (answer is GatewayResult.Approved && current.state == AttemptState.RESOLVED_NOT_PAID) {
                    return approved(current, answer)
                }
                return outcomeOf(current)
            }
            when (answer) {
                is GatewayResult.Ambiguous -> if (now() >= deadline) {
                    journal.transition(ref, AttemptState.UNKNOWN, answer.reason)
                    return outcomeOf(journal.get(ref)!!)
                }
                else -> return settle(ref, answer)
            }
            wait = policy.betweenMs
        }
    }

    /** Waits [ms], or less if a person decides meanwhile. True when they did. */
    private suspend fun pause(ref: BillingRef, ms: Long): Boolean {
        val waker = wakers.getOrPut(ref) { CompletableDeferred() }
        if (journal.get(ref)?.state?.final == true) return true
        withTimeoutOrNull(ms) { waker.await() }
        return journal.get(ref)?.state?.final == true
    }

    private fun outcomeOf(a: Attempt): Outcome = when (a.state) {
        AttemptState.SUCCESS, AttemptState.RESOLVED_PAID -> Outcome.Paid(a)
        AttemptState.DECLINED, AttemptState.RESOLVED_NOT_PAID -> Outcome.NotPaid(a.note)
        AttemptState.PAID_AFTER_CANCEL -> Outcome.NeedsReview(a.ref, "paid after the cashier cancelled: book the bill or refund it")
        AttemptState.NEEDS_REVIEW -> Outcome.NeedsReview(a.ref, a.note)
        AttemptState.UNKNOWN, AttemptState.STARTING, AttemptState.IN_FLIGHT -> Outcome.Unknown(a.ref)
    }
}
