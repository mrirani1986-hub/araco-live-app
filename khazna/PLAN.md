# الخزنة (Khazna) — Plan

Native Android cash-management app for a cashier holding company cash in USD and LBP.
Kotlin · Jetpack Compose · Material 3 · Room · single activity · MVVM + domain layer.
Fully offline, no `INTERNET` permission. minSdk 26, target/compile SDK 36.

## Architecture

```
app/src/main/java/com/khazna/app/
  domain/     money rules — pure Kotlin + services that run each operation in ONE Room transaction
    Money.kt          Currency, formatting, LBP<->USD conversion (Long only, never Float/Double)
    Errors.kt         typed business errors with plain-Arabic messages
    CashService.kt    every write: receipts, payments, advances, floats, transfers, exchange,
                      bank deposit, handover, sessions open/close/reopen, void
    Queries.kt        balances & statements, always summed from movements / party entries
    WhereReport.kt    "where did the money go" equation builder
  data/       Room entities, DAOs, database, migrations, settings store
  report/     Report model → Compose viewer, PDF (PdfDocument + StaticLayout), XLSX (hand-written OOXML)
  backup/     encrypted backup / restore (AES-GCM, PBKDF2), automatic daily backups
  security/   PIN hashing (PBKDF2 + salt), app lock, biometric
  ui/         Compose screens, ViewModels, theme, keypad, navigation
```

## Money rules (enforced in `domain`)

* Amounts are `Long` in the smallest unit: USD cents, LBP whole liras.
* Rate = `Long` LBP per 1 USD, copied onto every voucher, movement and party entry.
* Cash balances are **never stored**: `SUM(cash_movements.amount)` per box & currency.
* Receivables (customers, employee advances, work floats) are **never stored**: `SUM(party_entries.amount)`.
* Every write runs inside `db.withTransaction { }`; numbering, movements, party entries,
  expense lines and the activity log are all in the same transaction.
* No UPDATE/DELETE on financial rows. A void creates a VOID voucher whose rows are exact negatives
  of the original, links both ways (`voidOfId` / `voidedById`) and requires a reason.
  The only update allowed is setting `status=VOIDED, voidedById` on the original.
* Numbers: `PREFIX-YYYY-NNNN` from `voucher_seq(type, year, last)`, incremented in the same
  transaction → a rolled-back save leaves no gap.
* A movement is refused if the box has no OPEN session, or if it would make the box negative.
* Each form carries a `requestKey` (UUID, unique index). Saving the same key twice returns the
  first voucher, so a double tap can never create two records.

## Database schema (Room, version 1)

| table | columns |
|---|---|
| `boxes` | id, name, kind (MAIN/PETTY/OTHER), pettyTargetUsd, pettyTargetLbp, active, sortOrder, createdAt |
| `sessions` | id, boxId, status (OPEN/CLOSED), openedAt, openExpectedUsd/Lbp, openCountedUsd/Lbp, openNote, closedAt, closeExpectedUsd/Lbp, closeCountedUsd/Lbp, closeNote, reopenCount |
| `session_counts` | id, sessionId, phase (OPEN/CLOSE), currency, denomination, quantity |
| `vouchers` | id, number (unique), type, year, seq, createdAt, boxId, toBoxId, sessionId, customerId, employeeId, payee, categoryId, description, amount, currency, amount2, currency2, rate, status (ACTIVE/VOIDED), voidOfId, voidedById, voidReason, photoPath, invoiceRef, requestKey (unique) |
| `voucher_seq` | type+year (PK), last |
| `cash_movements` | id, voucherId, boxId, sessionId, currency, amount (signed: + in / − out), kind, rate, createdAt |
| `party_entries` | id, voucherId, partyType (CUSTOMER/ADVANCE/FLOAT), customerId, employeeId, floatId, currency, amount (signed: + they owe more), kind, rate, createdAt |
| `expense_lines` | id, voucherId, categoryId, currency, amount (signed), source (DIRECT/FLOAT/SALARY), description, photoPath, createdAt |
| `floats` | id, employeeId, issueVoucherId, boxId, currency, amount, issuedAt, settledAt, settleVoucherId, status (OPEN/SETTLED) |
| `customers` | id, name, phone, createdAt, active |
| `employees` | id, name, phone, advanceLimitUsd, advanceLimitLbp, createdAt, active |
| `categories` | id, name, active, sortOrder |
| `settings` | key (PK), value |
| `activity_log` | id, at, action, entity, entityId, details |

Voucher types and prefixes: OPN opening, REC receipt, PAY payment, ADV advance, ARP advance repaid in cash,
DED advance deducted from salary (cashless), SAL salary paid with deduction, FLT float issued, FLS float settled,
TRF transfer (incl. petty top-up), EXC exchange, BNK bank deposit, HND handover to owner,
INV customer amount due / opening balance, ADJ count difference (open or close), VOD void.

Cash movement kinds drive the "where did the money go" report: OPENING, CUSTOMER_IN, EXPENSE_OUT,
ADVANCE_OUT, ADVANCE_REPAY_IN, SALARY_OUT, FLOAT_OUT, FLOAT_RETURN_IN, FLOAT_EXTRA_OUT, TRANSFER_IN,
TRANSFER_OUT, EXCHANGE_IN, EXCHANGE_OUT, BANK_OUT, HANDOVER_OUT, DIFF.

"Where did the money go" (per currency): opening + Σ in by source − Σ out by destination = closing.
Expenses = direct expense cash + float purchases; "open floats (net change)" = float cash out − float returns
− float purchases, so the equation always balances to the last lira. Transfers between boxes cancel
when all boxes are selected.

## Build order (one commit per stage, build + tests green)

1. Money logic + unit tests (incl. the 13-step scenario)
2. Boxes and sessions
3. Operations
4. Customers and employees
5. Home
6. Reports and export (PDF + XLSX)
7. Security and backup
8. Design polish, screenshots, README, signed APK

## Verification without an emulator

This container has no `/dev/kvm`, so the Android emulator cannot run. Screens are rendered on the JVM with
Robolectric native graphics + Roborazzi (real Android text layout, Arabic RTL) and saved as PNGs;
PDFs are rendered by the same canvas code into images; XLSX files are opened with openpyxl.
