# Field notes: what went wrong, and what changed

Each note: what the stores saw, what was really happening, the fix, and what keeps it fixed. They are the
reason the code looks the way it does.

## 1. The browser was too old

**Seen:** Odoo's web point of sale would not run on the terminal.
**Cause:** the terminals run Android 7.1. Its system WebView is far older than what Odoo 19's POS needs, and the
terminal vendor does not allow it to be updated or another browser to be installed.
**Fix:** a native Kotlin app. It also had to be native anyway: the payment SDK's App-to-App mode only talks to an
installed Android app with a registered package name.
**Kept fixed by:** the decision record. Nobody re-proposes a WebView wrapper without new facts.

## 2. "Busy" was read as "declined"

**Seen:** UPI bills closed as "not paid" while the customer was still paying on their phone; cashiers then took
cash, and some customers paid twice.
**Cause:** the SDK maps every non-zero response code to "failed". When the payment app was busy (open on another
screen, printing, settling), it answered with a "busy" code, and the till read that as a decline, on the sale
and on the follow-up status check.
**Fix:** "busy" is unknown, never a decline, on every path: the sale, the status checks, after a restart, late
answers. UPI keeps asking for a fixed window, measured in time; then the payment waits on a bar for the cashier.
This repo's core does it; in the production app the fix ships in the next release.
**Kept fixed by:** `busy is never a decline` and `busy for the whole window ends unknown` in
`PaymentCoordinatorTest`.

## 3. The cashier's decision waited behind the terminal

**Seen:** during a status check, Force done and Cancel did nothing for up to 45 seconds.
**Cause:** one lock guarded both the status call and the cashier's decision, and a status call could take 45 s.
**Fix:** decisions are journal writes that never wait for the terminal; each status call has its own short limit.
**Kept fixed by:** `the cashier's decision lands at once, even with a status call out`.

## 4. A late approval after a Cancel was dropped

**Seen:** a customer showed a successful UPI payment for a bill the till said was cancelled.
**Cause:** after the cashier cancelled, the attempt was final, and the terminal's later "approved" was ignored
as a repeat.
**Fix:** an approval after a Cancel becomes `PAID_AFTER_CANCEL`: a red bar that blocks closing the day until a
supervisor books the bill or refunds it.
**Kept fixed by:** `an approval after a cancel is kept, never dropped`.

## 5. A second tap charged later, by itself

**Seen:** in an on-device test, a CARD tap made while the terminal was still busy started a charge 10 to 25
seconds later.
**Cause:** the second request waited on a lock instead of being refused.
**Fix:** one payment in flight per device; anything else is refused at once with "nothing was charged".
**Kept fixed by:** `a second tap while the terminal works starts nothing`.

## 6. Loyalty points were never booked

**Seen:** customers' points did not grow after till sales.
**Cause:** sending an order to Odoo records the reward lines but does not move points. Odoo's web POS makes a
second call to confirm the programs, and the till did not.
**Fix:** after each order, the till confirms its loyalty programs with the **net** change, earned minus spent.
Sending only "minus the cost" was refused for any customer whose balance alone was under the reward.
**Kept fixed by:** `Odoo gets the net change, not just the cost`; the pending confirmation is kept like an
unsent order and blocks closing the day.

## 7. New customers lost their phone numbers

**Seen:** new customers got no WhatsApp bill, could not use their points, and could not be found by number.
**Cause:** not the till. An Odoo automation classified contacts created by a sales-team user as businesses, and
moved their phone number to another field. The till's integration user happened to be on the sales team.
**Fix:** the automation was narrowed in Odoo, the affected contacts repaired by a dry-run-first script, and the
missed bills re-sent. The till now reads a new customer back and warns if Odoo did not keep the number.
**Lesson:** an integration user's rights and team memberships are part of the integration.

## 8. Rate limits came from bursts, not volume

**Seen:** "too busy" (HTTP 429) answers at peak hours; prices hung on the till.
**Cause:** a till's start-up sent dozens of calls in seconds, and a 429 during a load was treated as "offline",
which triggered a full reload every minute. A replay of the busiest real hour against a model of the limit
showed short bursts, not total volume, caused the 429s.
**Fix:** three lanes (sale, cashier, background), at most two calls in flight, background calls paced to about
one a second, Retry-After honoured in full; the catalogue loaded in one call through Odoo's own POS loader
instead of ~25; customer search served from a local index.

## 9. Selling while Odoo is out of reach, without tax math

**Seen:** a store's internet went down at peak time.
**Constraint:** the till must not work out taxes itself (Odoo is the only tax authority).
**Fix:** the till saves Odoo's own answers for the exact tax set, price, quantity and fiscal position, and sells
only what Odoo has priced before, only while Odoo's taxes are recently confirmed. The paid orders wait in the
outbox; a total Odoo later refuses goes to a supervisor.

## 10. The saved prices did not last

**Found in review:** the saved answers were emptied at every session open and close.
**Cause:** the two ways the till loads from Odoo labelled the tax data differently, and any change in the label
cleared the cache.
**Fix:** one label on both paths. A cheap fix with a large effect, found by reading the code against the
measurements rather than by adding a new feature.

## 11. The signing key

**Seen:** a release was built with the wrong key, and the store system refused it.
**Lesson:** an Android app's signing key can never be replaced; lose it and no update can ever be installed over
the app again. The fix: a copy in the company's password manager plus one offline encrypted backup, its
fingerprint checked before every release, and version codes never reused.
