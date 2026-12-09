# Loyalty points and rewards, through Odoo

The till uses Odoo's loyalty programs as they are. It adds no rules of its own: if a reward is wrong, it is
wrong in Odoo, and fixed there for the web POS and the till at once.

## Where the rules come from

Odoo's own POS loader (`pos.session.load_data`) gives the till the programs, rules and rewards for the store's
open session. A program limited to other stores, or outside its dates, never reaches the till. The customer's
balance is their `loyalty.card`, read live when they are picked.

## On a bill

```
Customer: 46 points          Bill: ₹269.00
This bill earns:  +26        (1 point per ₹10)
Available:         72        (Odoo counts this bill's points before payment)
Reward that fits:  ₹50 off for 50 points
Charged:          ₹219.00
Points after:      22        (46 + 26 − 50)
```

1. **Earned points count before payment.** Odoo's POS does this ("real coupon points"), and the till must
   match it, or Odoo refuses an order the till has already charged.
2. **The biggest reward that fits** both the points and the bill is offered; the cashier applies it.
3. **The reward goes as reward lines,** one per tax group, split in proportion to what each group carries; the
   last group takes the rounding remainder, so the parts add up to the reward to the paisa. Each part is priced
   by Odoo's `compute_all`, so the GST on the bill falls correctly.
4. **The order is sent** through `pos.order.sync_from_ui` with the reward lines flagged as Odoo's web POS flags
   them (`is_reward_line`, `reward_id`, `points_cost`).
5. **The points are booked** with a second call, `confirm_coupon_programs`, carrying the net change. Sending the
   order alone moves no points.

## Things that went wrong

- Points were never booked until the confirm call was added (field note 6).
- "Minus the cost" was refused for customers whose balance alone was under the reward; the net change works.
- Two discounts that both apply to the whole bill: Odoo keeps only the larger one, and so does the till.
- A reward on a card whose last booking had not reached Odoo yet is refused, so a customer cannot spend the same
  points twice on two tills.

Code: [`Loyalty.kt`](../src/main/kotlin/dev/tillwright/loyalty/Loyalty.kt), tests: `LoyaltyTest`.
