package dev.tillwright.odoo

import dev.tillwright.core.Paise
import dev.tillwright.loyalty.RewardLine

/**
 * Odoo 19's JSON-2 API: `POST /json/2/<model>/<method>`, named arguments in the body, a bearer key per till.
 * (XML-RPC and JSON-RPC are deprecated in Odoo 19 and removed in Odoo 22, so a till built today uses JSON-2.)
 */
data class OdooCall(val model: String, val method: String, val args: Map<String, Any?>) {
    val path get() = "/json/2/$model/$method"
}

/** How an Odoo answer is handled. Each kind has one policy, so no screen invents its own retry. */
enum class ErrorKind {
    /** Busy (429), down (502/503/504) or no network: wait and send again. 429 waits Retry-After in full. */
    TRANSIENT,

    /** The till's key was refused (401): pause background calls, show a red bar, keep selling into the outbox. */
    AUTH,

    /** No open session to book into: wait, without counting attempts, until one opens. */
    NO_SESSION,

    /** Odoo refused the content (422, 404, 500): kept, shown to a supervisor, never silently dropped. */
    REJECTED,
    ;

    companion object {
        /** [odooName] is Odoo's exception class (`odoo.exceptions.UserError`), [message] its text. */
        fun of(httpStatus: Int, odooName: String? = null, message: String? = null): ErrorKind = when {
            httpStatus == 429 || httpStatus in 502..504 || httpStatus == 0 -> TRANSIENT
            httpStatus == 401 -> AUTH
            // A 403 AccessError is a rights problem on one record, not a bad key.
            httpStatus == 403 && odooName?.endsWith("AccessDenied") == true -> AUTH
            odooName?.endsWith("UserError") == true && message?.contains("session", ignoreCase = true) == true -> NO_SESSION
            else -> REJECTED
        }
    }
}

data class SaleLine(val productId: Int, val qty: Int, val unitPrice: Paise, val taxIds: List<Int>, val totalIncl: Paise, val totalExcl: Paise)

data class SalePayment(val methodId: Int, val amount: Paise, val transactionId: String?)

/**
 * The paid order, shaped as Odoo's own web POS sends it to `pos.order.sync_from_ui`, so Odoo treats the
 * till's orders exactly like its own: stock, accounting, loyalty and the customer's WhatsApp bill all follow.
 *
 * [uuid] is fixed when the bill is paid and reused on every retry: Odoo de-duplicates by it, so a send whose
 * answer was lost can be sent again without creating a second order.
 */
data class PaidOrder(
    val uuid: String,
    val sessionId: Int,
    val partnerId: Int?,
    val lines: List<SaleLine>,
    val rewards: List<RewardLine>,
    val payments: List<SalePayment>,
) {
    val total: Paise get() = Paise(lines.sumOf { it.totalIncl.value } + rewards.sumOf { it.amount.value })

    fun toSyncCall(rewardTotals: Map<RewardLine, Pair<Paise, Paise>>): OdooCall {
        val paid = Paise(payments.sumOf { it.amount.value })
        // Odoo recomputes and refuses an order whose payments do not equal its total: check here first.
        check(paid == total) { "payments $paid do not equal the total $total" }
        fun money(p: Paise) = p.value / 100.0
        val orderLines = lines.map { l ->
            listOf(0, 0, mapOf(
                "product_id" to l.productId, "qty" to l.qty, "price_unit" to money(l.unitPrice),
                "tax_ids" to listOf(listOf(6, 0, l.taxIds)),
                "price_subtotal_incl" to money(l.totalIncl), "price_subtotal" to money(l.totalExcl),
            ))
        } + rewards.map { r ->
            val (incl, excl) = rewardTotals.getValue(r) // priced by Odoo's own tax engine, never by the till
            listOf(0, 0, mapOf(
                "is_reward_line" to true, "reward_id" to r.rewardId, "points_cost" to r.pointsCost, "qty" to 1,
                "price_unit" to money(r.amount), "tax_ids" to listOf(listOf(6, 0, r.taxIds)),
                "price_subtotal_incl" to money(incl), "price_subtotal" to money(excl),
            ))
        }
        val order = mapOf(
            "uuid" to uuid, "session_id" to sessionId, "partner_id" to partnerId, "state" to "paid",
            "amount_total" to money(total), "amount_paid" to money(paid),
            "lines" to orderLines,
            "payment_ids" to payments.map { p ->
                listOf(0, 0, mapOf("payment_method_id" to p.methodId, "amount" to money(p.amount), "transaction_id" to p.transactionId))
            },
        )
        return OdooCall("pos.order", "sync_from_ui", mapOf("orders" to listOf(order)))
    }
}
