package dev.tillwright.odoo

import kotlin.math.min
import kotlin.random.Random

/**
 * Paid but not yet in Odoo is a first-class state, not an error. The terminal took the money; if Odoo is out
 * of reach, the order waits here and is sent again, for as long as it takes, with backoff and jitter so many
 * tills coming back online do not all send at the same second. Nothing is ever dropped: a refused order is
 * kept and shown to a supervisor, and closing the session is refused while anything is still here.
 */
class Outbox(private val random: Random = Random.Default) {
    data class Entry(val order: PaidOrder, val attempts: Int = 0, val nextAt: Long = 0, val kind: ErrorKind? = null, val message: String? = null)

    private val entries = linkedMapOf<String, Entry>()

    fun add(order: PaidOrder) {
        entries.putIfAbsent(order.uuid, Entry(order))
    }

    fun due(now: Long, max: Int = 10): List<Entry> =
        entries.values.filter { it.nextAt <= now }.take(max)

    fun sent(uuid: String) {
        entries.remove(uuid)
    }

    fun failed(uuid: String, kind: ErrorKind, now: Long, message: String? = null) {
        val e = entries[uuid] ?: return
        val attempts = if (kind == ErrorKind.NO_SESSION) e.attempts else e.attempts + 1
        val wait = when (kind) {
            ErrorKind.TRANSIENT -> backoff(attempts)
            ErrorKind.AUTH -> 5 * 60_000L
            ErrorKind.NO_SESSION -> 60_000L
            ErrorKind.REJECTED -> 60 * 60_000L
        }
        entries[uuid] = e.copy(attempts = attempts, nextAt = now + wait, kind = kind, message = message)
    }

    /** Session close is refused while this is not empty: the day's figures would be wrong. */
    val blocksSessionClose get() = entries.isNotEmpty()

    val size get() = entries.size

    private fun backoff(attempts: Int): Long {
        val base = min(15 * 60_000L, 2_000L shl min(attempts, 9))
        return base / 2 + random.nextLong(base / 2 + 1)
    }
}
