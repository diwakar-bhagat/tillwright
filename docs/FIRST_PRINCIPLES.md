# First principles: the ten invariants

A till is a small program that moves real money, many times a day, on a device on a shop counter with bad Wi-Fi.
The design started from what must never happen. Each rule below is enforced in one place and proven by a test: six in this repo's core, the other four in the
production app, which is private.

| # | Invariant | Why | Where |
|---|---|---|---|
| I1 | Money is whole paise in a `Long`. No `Double` or `Float` where money is. | Binary floats cannot hold 0.1; a till off by a paisa is wrong. | `core/Paise.kt` |
| I2 | Odoo is the only price and tax authority. The till charges Odoo's total. | Two tax engines disagree eventually, and the books are Odoo's. | production app: pricing calls `compute_all` |
| I3 | One payment in flight per device. | The terminal itself has one slot; a queued second charge is a double charge. | `PaymentCoordinator.saleSlot` |
| I4 | Persist before acting: the attempt is in the journal before the terminal hears of it. | A crash between "asked" and "recorded" loses a payment. | `PaymentCoordinator.pay` |
| I5 | No automatic retry after an unclear card answer: a person decides. | A retried card can be a second charge. | `NEEDS_REVIEW` |
| I6 | The amount the terminal took must equal the bill. | Anything else is a mistake to look at, not a sale. | `PaymentCoordinator.approved` |
| I7 | Paid but not in Odoo is kept and sent again, idempotently. | The money is taken; the order must arrive exactly once. | `odoo/Outbox.kt`, order UUID |
| I8 | Printing never un-pays an order. | Paper runs out; the sale is still a sale. | production app: the receipt prints after booking |
| I9 | The day cannot close with anything unsettled. | Open payments, unsent orders or unbooked points would make the day's figures wrong. | production app: session close checks |
| I10 | No keys, passwords, card numbers or phone numbers in source or logs. | Logs travel; secrets in them leak. | production app: redaction before every log line |

## How the rules were used

- **To say no.** Local tax math would have made the till faster; it was refused until it can run silently next
  to Odoo's prices and prove it matches on every bill, and until the owner decides to change I2.
- **To review.** Every change to a payment path is read against I3 to I6. Every new finding is checked by someone
  trying to disprove it before it is acted on.
- **To hand over.** A new engineer reads these ten rules first; the decision log explains each exception.
