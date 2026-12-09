# Architecture

## Layers

The production app's layers. This repo carries `core`, `payment` (with the gateway interface), `loyalty`
and `odoo`; the rest is in the private app.

| Layer | Holds | Depends on |
|---|---|---|
| `core` | money (`Paise`), clock, redaction, logging | nothing |
| `odoo` | JSON-2 client, catalogue, pricing, orders, sessions, customers, loyalty reads | core |
| `gateway` | `PaymentGateway`, the one SDK adapter, a fake terminal | core |
| `payment` | `PaymentCoordinator`, the journal, reconciliation after a restart | core, gateway, data |
| `receipt` | the printed bill, as pure text layout | core |
| `data` | Room: payment journal, outbox, saved prices, open bills | core |
| `ui` | Compose screens and one ViewModel | everything above |

Manual dependency injection: one `AppContainer`, no DI framework. On Android 7.1 fewer moving parts is worth more
than less wiring.

## Odoo traffic

It was designed for up to twenty stores on one Odoo Online database, whose rate limit is not published. The client was designed for
the worst case: one shared limit.

- **Lanes:** a sale beats a cashier tap beats background work. At most two calls in flight per till; background
  calls run alone, about one a second.
- **429:** wait the full Retry-After, plus jitter; each lane gives up after its own budget (sale: then the
  outbox). A 429 is never "offline".
- **Loading:** one call to Odoo's own POS loader instead of ~25 separate reads; then only what changed since the
  last answer, every two minutes (five during a rush).
- **Per bill:** about three calls, from a replay of the real bill mix against a model of the limit.

## Payments

`PaymentCoordinator` owns the state machine (see the README). The terminal is reached through one interface,
`PaymentGateway`; only the adapter behind it imports the vendor SDK. All SDK calls run off the main thread, and
the SDK's own single slot is respected: no status check is sent while another operation is running.

## Releases

Signed with one key, forever. Built on one trusted machine, sent to the terminal vendor, reviewed, and pushed to
the terminals by serial number: one store first, then the rest. Version codes only go up and are never reused.
