package dev.tillwright.payment

import dev.tillwright.core.Paise
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Every state a payment attempt can be in. The journal is written BEFORE the till acts, so after a
 * crash, a reboot or a pulled plug, the next start knows exactly which payments are still open.
 */
enum class AttemptState(val final: Boolean) {
    STARTING(false),
    IN_FLIGHT(false),
    UNKNOWN(false), // UPI: the terminal has not said; keep asking, or a person decides
    NEEDS_REVIEW(false), // card: never asked again automatically; a person decides
    SUCCESS(true),
    DECLINED(true),
    RESOLVED_PAID(true), // a person saw the money arrive ("Force done")
    RESOLVED_NOT_PAID(true), // a person saw it did not ("Cancel")
    PAID_AFTER_CANCEL(true), // the terminal approved after a person cancelled: book it or refund it
}

data class Attempt(
    val ref: BillingRef,
    val orderId: String,
    val amount: Paise,
    val mode: PayMode,
    val state: AttemptState,
    val note: String = "",
    val transactionId: String? = null,
)

interface PaymentJournal {
    suspend fun insert(attempt: Attempt)

    suspend fun get(ref: BillingRef): Attempt?

    /** Moves [ref] to [to]. Returns the new row, or null when it is already final (nothing changes). */
    suspend fun transition(ref: BillingRef, to: AttemptState, note: String = "", transactionId: String? = null): Attempt?

    suspend fun open(): List<Attempt>
}

/** The journal in memory, for tests and the demo. On the device it is a database table. */
class InMemoryJournal : PaymentJournal {
    private val rows = linkedMapOf<BillingRef, Attempt>()
    private val lock = Mutex()

    override suspend fun insert(attempt: Attempt) = lock.withLock {
        require(attempt.ref !in rows) { "a billing reference is never reused" }
        rows[attempt.ref] = attempt
    }

    override suspend fun get(ref: BillingRef) = lock.withLock { rows[ref] }

    override suspend fun transition(ref: BillingRef, to: AttemptState, note: String, transactionId: String?) = lock.withLock {
        val row = rows[ref] ?: return@withLock null
        if (row.state.final && to != AttemptState.PAID_AFTER_CANCEL) return@withLock null
        row.copy(state = to, note = note.ifEmpty { row.note }, transactionId = transactionId ?: row.transactionId).also { rows[ref] = it }
    }

    override suspend fun open() = lock.withLock { rows.values.filter { !it.state.final } }
}
