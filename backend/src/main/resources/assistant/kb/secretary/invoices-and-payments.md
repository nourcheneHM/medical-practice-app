---
id: secretary.invoices
title: Invoices and desk payments
module: billing
audience: [secretary]
status: implemented
---

# Invoices and desk payments

{{menu.invoices}} is for the secretary. Doctors and the administrator have no access to patients' invoices.

## Create an invoice
An invoice is created from a completed appointment: click {{btn.newInvoice}}, choose the appointment, add lines from the price list (leave the price empty to apply the list price), then save the draft. Never write a diagnosis on an invoice.

## Issue
{{btn.issue}} gives the final number (F-YYYY-NNNNNN); the invoice can then no longer change and the patient sees it. An issued invoice without payment can be cancelled with a reason; it keeps its number.

## Desk payment
Open the invoice, click {{btn.recordPayment}}, enter the amount (at most 3 decimals) and the method: cash, cheque, card on the practice terminal, or bank transfer. The reference field is for a cheque number or transfer reference: never a card number. A receipt is available for each payment.

## Alerts and export
{{tab.alerts}} lists online payments to be checked by the administrator; they block payments on the invoice until resolved. {{tab.csv}} downloads invoices or payments for up to 366 days.
