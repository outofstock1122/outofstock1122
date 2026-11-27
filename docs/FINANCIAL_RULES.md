# Financial calculation rules

Single source of truth: `domain/.../accounting/AccountingRules.kt`. Every write recomputes each transaction's
`accountingKind` (EXPENSE, INCOME, EXPENSE_REDUCTION, NONE); every statistic is a SQL sum over that column,
so dashboard, analytics, budgets, calendar and the assistant always agree.

## Money
- Stored as `Long` minor units + ISO currency. No floating point anywhere in money paths.
- Parsing/conversion via `BigDecimal`; rounding to minor units is **HALF_EVEN** (banker's rounding).
- Mixing currencies in arithmetic throws.

## What counts
| Situation | Counted as |
|---|---|
| Purchase, bank commission, loan repayment (debit) | Expense |
| Pending hold | Expense (setting: can be turned off) |
| Cash withdrawal | Expense (setting: can be turned off) |
| External transfer out / in | Expense / Income |
| Income (salary etc.) | Income |
| Refund | Reduces expenses (EXPENSE_REDUCTION), inherits the original's category & group |
| Declined, cancelled, reversed | Not counted |
| Internal transfer (own accounts/cards), credit-card repayment | Not counted |
| Excluded by user | Not counted |
| Possible duplicate awaiting review | Not counted until confirmed distinct |
| Foreign currency without a configured rate | Not included in primary-currency totals; flagged |

Net expenses = Σ expense − Σ refunds. Net cash flow = income − net expenses.

## Refunds
The original purchase is never modified in amount. Refunds are separate transactions linked by `refundOfId`.
Original status becomes PARTIALLY_REFUNDED / FULLY_REFUNDED from the linked refund total; refunds may never exceed
the original. Refunds without a merchant are never auto-linked (go to Data quality).

## Reversals / cancellations
Applied to the original only when it is reliably identified (same amount, no merchant/card conflict, clear winner).
Otherwise recorded as an unresolved REVERSAL (not counted) for manual linking.

## Internal transfers
Both sides are linked and neutral. Auto-linked only between the user's own registered cards (opposite direction,
same amount & currency, within 30 min, different cards); otherwise suggested in Data quality.

## Loan repayments
Counted as expenses. Principal/interest/fee fields exist but are filled only when the source states them — never estimated.

## Currency conversion
Explicit user-entered rates only (`1 FOREIGN = rate PRIMARY`, effective-from date). Changing rates or primary currency
re-converts all transactions (audit-logged). Original amount and currency are always kept.

## Periods & time
Days, months and years are computed in the configured time zone (default Asia/Yerevan, UTC+4, no DST).
`occurredAt` = time stated in the notification when present, else the notification post time.
