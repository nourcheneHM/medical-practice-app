---
id: admin.billing
title: Price list, settings, audit and exports
module: administration
audience: [admin]
status: implemented
---

# Price list, settings, audit and exports

The administrator sees billing as metadata only, never patients' invoices.

## Billing
In {{menu.billing}}: {{tab.priceList}} (add a service with {{btn.newService}}; a service is never deleted, only made inactive), {{tab.ledger}} (correct a desk payment with {{btn.correct}} and a reason), {{tab.alerts}} (check the payment in the Stripe test dashboard, then {{btn.handle}}), and {{tab.csv}}.

## Practice settings
{{menu.settings}}: practice name, address, phone, tax ID and invoice footer, printed on invoices and receipts.

## Practice stamp
The {{section.stamp}} card in {{menu.settings}}: {{btn.addStamp}} uploads a PNG or JPEG image (512 KB at most, 50 to 2000 pixels per side). It is printed on every invoice issued and every payment receipt from then on, whoever downloads them. {{btn.replaceStamp}} and {{btn.removeStamp}} never change documents already issued: they keep the stamp they were issued with. The stamp is an image, not an electronic signature.

## Audit log
{{menu.audit}} shows who read or changed what, as metadata only (no names, no content). Reading the log is itself recorded. Entries can never be edited or deleted.

## Statistics
{{menu.reporting}} downloads aggregated, anonymous statistics as CSV. The charts are in {{menu.statistics}}.
