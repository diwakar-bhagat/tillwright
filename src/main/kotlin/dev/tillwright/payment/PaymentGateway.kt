package dev.tillwright.payment

import dev.tillwright.core.Paise
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random

enum class PayMode { CARD, UPI }

/**
 * The reference the terminal knows a payment by. A new one for every attempt, never reused for a new
 * charge: asking "what happened to X?" only works if X names exactly one attempt.
 */
@JvmInline
value class BillingRef(val value: String) {
    companion object {
        private val STAMP = DateTimeFormatter.ofPattern("yyMMddHHmmss")
        private const val ALNUM = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        /** `<till code><yyMMddHHmmss><3 random>`, letters and digits only, at most 20 characters. */
        fun next(till: String, now: LocalDateTime = LocalDateTime.now(), random: Random = Random.Default): BillingRef {
            require(till.length in 1..5 && till.all { it.isLetterOrDigit() }) { "till code: 1 to 5 letters or digits" }
            val tail = (1..3).map { ALNUM[random.nextInt(ALNUM.length)] }.joinToString("")
            return BillingRef(till.uppercase() + now.format(STAMP) + tail)
        }
    }
}

data class SaleRequest(val ref: BillingRef, val amount: Paise, val mode: PayMode)

/** What the terminal answered, in the till's own words. Only the gateway adapter knows the SDK's types. */
sealed interface GatewayResult {
    /** Paid. [amount] and [transactionId] are what the terminal reported; either can be missing. */
    data class Approved(val amount: Paise?, val transactionId: String?) : GatewayResult

    /** A definite no from the bank or the customer: nothing was taken. */
    data class Declined(val code: String?, val message: String?) : GatewayResult

    /** Nobody knows yet: a timeout, a dropped connection, or the terminal saying it is busy. */
    data class Ambiguous(val reason: String) : GatewayResult

    /** The request never reached the terminal (no app, bad setup). Nothing can have been charged. */
    data class Rejected(val reason: String) : GatewayResult
}

interface PaymentGateway {
    suspend fun sale(request: SaleRequest): GatewayResult

    /** Ask the terminal what happened to [ref]. */
    suspend fun status(ref: BillingRef): GatewayResult
}

/**
 * The terminal's answers, read for what they actually prove.
 *
 * Lesson from the field: a payment app that is busy with something else answers with an error code,
 * and an SDK that maps every non-zero code to "failed" turns "I'm busy" into "declined". The customer
 * may still be paying. So codes that only say "not now" are unknown, never a decline. The list is exact
 * codes, each confirmed with the vendor; a prefix or padding rule can catch a real bank decline by accident.
 */
object TerminalAnswers {
    /** Codes that say the terminal could not look at the payment right now. Fill from the vendor's code list. */
    val BUSY_CODES: Set<String> = setOf("9")

    fun read(result: GatewayResult): GatewayResult = when (result) {
        is GatewayResult.Declined ->
            if (result.code?.trim() in BUSY_CODES) GatewayResult.Ambiguous("terminal busy (${result.code})") else result
        // An "approved" with neither an amount nor a transaction id proves nothing: check again.
        is GatewayResult.Approved ->
            if (result.amount == null && result.transactionId == null) GatewayResult.Ambiguous("approved without details") else result
        else -> result
    }
}
