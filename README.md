<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/media/hero-dark.svg">
  <img alt="Tillwright, a till built never to lose a payment: a receipt prints a café sale with a 100-point loyalty reward, paid by UPI." src="docs/media/hero-light.svg" width="100%">
</picture>

<p align="center">
  <a href="https://diwakarbhagat.com/work/tillwright/demo/"><b>Try the live demo</b></a>
  &nbsp;·&nbsp;
  <a href="docs/FIELD_NOTES.md"><b>What went wrong in real stores</b></a>
  &nbsp;·&nbsp;
  <a href="#work-with-me"><b>Work with me</b></a>
</p>

<p align="center">
  <a href="https://kotlinlang.org"><img alt="Kotlin 2.0" src="https://img.shields.io/badge/Kotlin-2.0-0071e3?logo=kotlin&logoColor=white"></a>
  <a href="https://developer.android.com/compose"><img alt="Production app: Jetpack Compose on Android 7.1+" src="https://img.shields.io/badge/app-Compose%20·%20Android%207.1%2B-1d1d1f?logo=jetpackcompose&logoColor=white"></a>
  <a href="https://www.odoo.com/documentation/19.0/developer/reference/external_api.html"><img alt="Odoo 19 JSON-2" src="https://img.shields.io/badge/Odoo-19%20JSON--2-714B67?logo=odoo&logoColor=white"></a>
  <a href="LICENSE"><img alt="MIT licence" src="https://img.shields.io/badge/licence-MIT-6e6e73"></a>
</p>

**Tillwright is a native Android point of sale that runs on the card terminal itself**, with Odoo as the system
of record. One device at the counter: the cashier rings up the bill, the customer pays by card, UPI or cash on
the same terminal, loyalty points come off and go on, and the receipt prints. Built and run in production by
[Diwakar Bhagat](https://diwakarbhagat.com) for a multi-store retail and café chain in India.

**What is in this repo:** an independent rewrite of the till's core, written fresh for this page: the payment
state machine, the loyalty rules, the order Odoo receives and the outbox, with 24 tests. The production app
(Compose screens, Room, the terminal SDK adapter, pricing, receipts, session close) belongs to the client and
stays private.

<p align="center">
  <img alt="A full sale on the till: three café drinks, the customer's 46 points plus 65 earned unlock a ₹100 reward, the customer pays ₹550 by UPI, and the receipt prints the points." src="docs/media/sale.gif" width="100%">
</p>

## Why stores switch to it

| What you get | How it works |
|---|---|
| **One device, one total** | The terminal is the till. No total typed twice, no payment on one machine and missing from the other. |
| **Built not to lose a payment** | Every attempt is written down before the terminal is asked and settled after any crash; a second charge is refused, or flagged for a refund. ([how](docs/FIRST_PRINCIPLES.md)) |
| **Loyalty that brings customers back** | Points and rewards from Odoo on every bill, counted before payment, printed on the receipt and booked in Odoo. ([how](docs/LOYALTY.md)) |
| **Sells when the internet drops** | Keeps selling what Odoo has priced before, and sends the bills when Odoo is back. |
| **Odoo stays the single source of truth** | Stock, accounting, GST and sessions follow from Odoo's own order flow, and Odoo's automations send the customer's WhatsApp bill. |
| **Made for Indian retail** | UPI and cards, GST included in prices, money kept to the paisa. |

## Screens

<table>
  <tr>
    <td colspan="2"><img alt="The cashier's screen: café menu with photos, the bill with a 100-point reward line, the customer's points and the pay buttons." src="docs/media/till.jpg"></td>
  </tr>
  <tr>
    <td width="60%"><img alt="The customer's screen: a UPI QR code for ₹550." src="docs/media/customer.jpg"><br><sub><b>The customer's screen.</b> Card PIN or UPI QR, on the terminal's second display.</sub></td>
    <td width="40%" align="center"><img alt="The printed receipt with the loyalty points block." src="docs/media/receipt.jpg" width="260"><br><sub><b>The receipt.</b> Points before, earned, used and now.</sub></td>
  </tr>
</table>

<sub>The menu photos in the screenshots are third-party works under their own licences, not the MIT licence:
see [docs/media/CREDITS.md](docs/media/CREDITS.md).</sub>

<p align="center">
  <img alt="The till on an Android card terminal, rendered in 3D under the word TILL." src="docs/media/terminal.jpg" width="100%">
</p>

## Work with me

**Running a D2C brand, a café chain or retail stores on Odoo?** I build tills like this one: native Android apps
on card terminals, wired to Odoo for prices, stock, customers and loyalty, with payments that do not get lost.

- **A till for your terminals**: catalogue, bills, card, UPI and cash, receipts, sessions and Z-reports.
- **Loyalty that works at the counter**: Odoo programs, rewards and points, live on the bill.
- **Odoo integrations that hold up**: rate limits, offline selling, outboxes, idempotent orders.
- **A codebase the next engineer can own**: invariants, tests, a decision log and a handover.

**[diwakarbhagat.com](https://diwakarbhagat.com)**: see the work and get in touch.

---

## The problem

The stores sold on Odoo's web point of sale and took cards and UPI on a separate payment terminal. Two
devices, two totals typed by hand, and every so often a payment that existed on one and not on the other.

The obvious fix, opening Odoo's web POS on the terminal itself, did not work. The terminals run Android 7.1,
whose built-in browser is years too old for Odoo 19's point of sale, and the vendor does not allow a newer one.
The payment terminal's App-to-App SDK only talks to a native Android app anyway.

So the till became a native app: **Kotlin, Jetpack Compose, coroutines, Room**, on the terminal's own screen,
talking to Odoo over its JSON-2 API and to the terminal's payment app through the SDK.

## First principles

A till moves real money, so the design started from what must never happen, and worked back:

| Never | So the till |
|---|---|
| Charge an amount Odoo did not work out | Charges exactly Odoo's total. Odoo is the only price and tax authority; the till has no tax math of its own. |
| Lose track of a payment after a crash | Writes the attempt to its journal **before** the terminal hears of it, and settles every open attempt on the next start. |
| Take the money twice | One payment in flight per device. An unclear answer is never retried: UPI is asked about by the same reference, a card goes to a person. |
| Read "not now" as "no" | Treats "busy" and "approved with no details" as unknown, never as declined or paid. |
| Lose a paid bill because Odoo was down | Keeps paid-but-not-sent orders in an outbox, retried forever, idempotent by a fixed UUID. |
| Round money | Keeps money as whole paise in a `Long`. No `Double` anywhere money is. |

These are written down as ten invariants, each pointing at the code that enforces it and the tests that prove
it. Six of them are in this repo's core; the other four live in the production app. [docs/FIRST_PRINCIPLES.md](docs/FIRST_PRINCIPLES.md)

## Architecture

```mermaid
flowchart LR
  UI[Compose screens<br/>till · customer · receipt] --> VM[ViewModel]
  VM --> PC[PaymentCoordinator<br/>state machine + journal]
  VM --> PR[Pricing<br/>Odoo's compute_all]
  VM --> LY[Loyalty<br/>Odoo programs]
  VM --> OS[Order sync + outbox]
  PC --> GW[PaymentGateway]
  GW -->|App-to-App SDK| T[(Terminal payment app)]
  PR --> OC[Odoo JSON-2 client<br/>lanes · pacing · 429]
  LY --> OC
  OS --> OC
  OC --> O[(Odoo 19)]
  PC --> DB[(Room: journal, outbox)]
  OS --> DB
```

- **Only one file imports the vendor SDK.** Everything else speaks the till's own types (`GatewayResult`),
  so an SDK upgrade touches one adapter, and the whole payment flow is tested against a fake terminal.
- **Odoo is the system of record.** Products, prices, taxes, customers, stock, loyalty and sessions live in
  Odoo. The till sends each paid order through `pos.order.sync_from_ui`, the same call Odoo's own web POS
  uses, so stock, accounting and the customer's WhatsApp bill (an Odoo automation) follow without custom server
  code. Loyalty points need one more standard call, `confirm_coupon_programs`.
- **Odoo Online allows no server-side modules**, so everything is done with Odoo's standard API.

More: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)

## The payment state machine

```mermaid
stateDiagram-v2
  [*] --> STARTING: journal first
  STARTING --> IN_FLIGHT: terminal asked
  IN_FLIGHT --> SUCCESS: approved, amount matches
  IN_FLIGHT --> DECLINED: definite no
  IN_FLIGHT --> NEEDS_REVIEW: card, unclear or wrong amount
  IN_FLIGHT --> UNKNOWN: UPI, no answer in 30 s
  UNKNOWN --> RESOLVED_PAID: cashier: Force done
  UNKNOWN --> RESOLVED_NOT_PAID: cashier: Cancel
  NEEDS_REVIEW --> RESOLVED_PAID
  NEEDS_REVIEW --> RESOLVED_NOT_PAID
  RESOLVED_NOT_PAID --> PAID_AFTER_CANCEL: terminal approves late
```

The cashier always has a way out (Force done or Cancel) and their decision lands at once, but nothing the
terminal says later is thrown away. Code: [`PaymentCoordinator.kt`](src/main/kotlin/dev/tillwright/payment/PaymentCoordinator.kt).

## Loyalty and rewards, through Odoo

The till does not run a loyalty system of its own; it uses Odoo's. Programs, rules and rewards come from
Odoo's POS loader for the store's session, so a store only sees the programs Odoo gives it. On a bill:

1. The customer's balance is read live from Odoo.
2. The points **this bill** earns count before payment, as in Odoo, so a customer just short of a reward
   can use it on the bill that gets them there.
3. The reward goes to Odoo as reward lines, split across the bill's tax groups, each priced by Odoo.
4. After the order is in, the till books the **net** change (earned minus spent). Sending only the cost
   was refused for anyone whose balance alone was under the reward.

[docs/LOYALTY.md](docs/LOYALTY.md) · code: [`Loyalty.kt`](src/main/kotlin/dev/tillwright/loyalty/Loyalty.kt)

## What went wrong, and what changed

The parts of the till that matter most were shaped by things that went wrong in real stores. A few:

- **"Busy" was read as "declined".** The SDK maps every non-zero code to failed. A payment app busy with
  something else said so with a code, and the till closed bills as unpaid while customers were still paying.
- **A late approval after a Cancel was dropped.** The customer had paid; the till had already moved on.
- **Loyalty points were never booked.** Sending the order does not move points in Odoo; a second call does.
- **A CRM automation emptied new customers' phone numbers**, so their WhatsApp bills silently stopped.
- **Rate limits came from bursts, not volume.** A budget for twenty tills on one database needed lanes and pacing.

Each one, with what was measured, the fix and the test that keeps it fixed: [docs/FIELD_NOTES.md](docs/FIELD_NOTES.md)

## How the work was run

- **Invariants before features.** Ten rules, each with the code that enforces it and a test.
- **A decision log.** Every behaviour change is written down with its reason and date, so the next engineer
  knows why, not just what.
- **Tests at three levels.** The production app has 500+ unit tests (this repo carries 24); on-device UI tests against a record-and-replay
  proxy of Odoo, so payment scenarios run without touching the live database; and an 87-case script for
  testing on a real terminal.
- **Adversarial review.** Every important claim checked by someone trying to disprove it, including the
  handover documents.
- **Safe operations.** No load or experiments on the live database during store hours; every live write
  needs the owner's yes; every script is a dry run unless told otherwise.

## Repository

```
src/main/kotlin/dev/tillwright/
  core/Paise.kt                  money as whole paise
  payment/PaymentGateway.kt      the terminal, in the till's own words; busy and empty answers
  payment/PaymentJournal.kt      persist before acting
  payment/PaymentCoordinator.kt  the state machine
  loyalty/Loyalty.kt             Odoo's loyalty rules: earning, rewards, tax-group split, net change
  odoo/Odoo.kt                   JSON-2 calls, error kinds, the paid order as Odoo's web POS sends it
  odoo/Outbox.kt                 paid but not yet in Odoo
docs/                            architecture, first principles, loyalty, field notes
```

```
./gradlew test        # 24 tests: money, payments, loyalty, the Odoo order
```

Kotlin 2.0, JDK 17+. MIT licence for the code and the author's own media; see [docs/media/CREDITS.md](docs/media/CREDITS.md)
for the menu photos in the screenshots.
