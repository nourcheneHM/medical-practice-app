---
id: patient.invoices
title: My invoices and online payment
module: billing
audience: [patient]
status: implemented
---

# My invoices and online payment

{{menu.myInvoices}} lists your issued invoices with their total, the amount left to pay and their state.

## Open an invoice
Click an invoice to see its lines, its payments and receipts. Download the invoice with PDF, and each receipt next to its payment.

## Pay online
On an invoice with an amount left to pay, click {{btn.payOnline}}. You are sent to the secure Stripe page (test mode in this project): the practice never sees or stores your card number. Back in the application, the invoice is checked for about a minute until the payment is confirmed.

## Not available online
Very small balances (under 0.500 TND) or amounts that are not a whole number of cents must be paid at the practice. If a payment is being checked, wait or contact the practice.

## An unfinished payment
If you left the Stripe page, use {{btn.resumePayment}}. Nothing is charged until the payment is confirmed.
