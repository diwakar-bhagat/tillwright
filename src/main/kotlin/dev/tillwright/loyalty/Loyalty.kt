package dev.tillwright.loyalty

import dev.tillwright.core.Paise
import dev.tillwright.core.sum

/**
 * A loyalty program as Odoo holds it: points earned for money spent, and rewards that cost points.
 * The till never invents a rule: [Program] is read from Odoo's own POS loader for the store's session,
 * so a program limited to other stores, or out of its dates, never reaches this till.
 */
data class Program(
    val id: Int,
    val name: String,
    /** Points per rupee spent, e.g. 0.1 = one point per ₹10. */
    val pointsPerRupee: Double,
    /** Largest first. */
    val rewards: List<Reward>,
)

data class Reward(val id: Int, val pointsCost: Int, val discount: Paise)

/** One line of the bill, by tax rate: what a reward is split across. */
data class TaxedAmount(val taxIds: List<Int>, val amount: Paise)

/** A reward line as Odoo books it: one per tax group, negative, flagged as a reward. */
data class RewardLine(val rewardId: Int, val taxIds: List<Int>, val amount: Paise, val pointsCost: Int)

data class Quote(
    val balance: Int,
    val earned: Int,
    /** Balance plus what this bill earns: Odoo counts both before payment (its "real coupon points"). */
    val available: Int,
    val best: Reward?,
)

object Loyalty {
    fun earned(program: Program, paid: Paise): Int = Math.floor(paid.value / 100.0 * program.pointsPerRupee).toInt()

    /**
     * Where a customer stands on this bill. The points the bill itself earns count: a customer just short of
     * a reward can use it on the bill that gets them there. That is Odoo's rule, and the till must match it,
     * or Odoo refuses the order the till already charged.
     */
    fun quote(program: Program, balance: Int, billTotal: Paise): Quote {
        val earn = earned(program, billTotal)
        val available = balance + earn
        val best = program.rewards
            .sortedByDescending { it.pointsCost }
            .firstOrNull { it.pointsCost <= available && it.discount <= billTotal }
        return Quote(balance, earn, available, best)
    }

    /**
     * The reward as Odoo books it: split across the bill's tax groups in proportion to what each carries,
     * the last group taking the rounding remainder, so the parts add up to the reward to the paisa.
     * Each part is then priced by Odoo's own tax engine; the till does no tax math of its own.
     */
    fun rewardLines(reward: Reward, lines: List<TaxedAmount>): List<RewardLine> {
        val groups = lines.groupBy { it.taxIds.sorted() }.map { (taxes, ls) -> taxes to ls.map { it.amount }.sum() }
        val gross = groups.map { it.second }.sum()
        require(gross > Paise.ZERO) { "a reward needs something to come off" }
        val off = minOf(reward.discount, gross)
        var left = off
        return groups.mapIndexed { i, (taxes, amount) ->
            // Integer math, rounded half up: no Double where money is.
            val share = if (i == groups.lastIndex) left else Paise(Math.addExact(Math.multiplyExact(Math.multiplyExact(off.value, amount.value), 2L), gross.value) / (2 * gross.value))
            left -= share
            RewardLine(reward.id, taxes, -share, if (i == 0) reward.pointsCost else 0)
        }
    }

    /**
     * What Odoo's confirm call receives: the NET change, earned minus spent. Sending only "-cost" is refused
     * for any customer whose balance alone is under the reward, even though the bill earns the difference.
     */
    fun netChange(earned: Int, spent: Int): Int = earned - spent
}
