# MyFinance — Installation & User Guide

## 1. Install on the Galaxy S26 Ultra
1. Copy `MyFinance-1.0.0-release.apk` to the phone (USB, Drive, Quick Share).
2. Open it in **My Files** and allow *Install unknown apps* for that app when asked.
3. Open MyFinance and follow onboarding.
4. **Notification access**: Settings → Monitored apps → *Open notification access settings* → enable MyFinance.
   On One UI, sideloaded apps may show the switch greyed out ("Restricted setting"). Fix:
   Settings → Apps → MyFinance → ⋮ (top right) → **Allow restricted settings**, then enable access again.
5. **Battery**: Settings → Apps → MyFinance → Battery → **Unrestricted**; and in
   Settings → Battery → Background usage limits, make sure MyFinance is not in *Sleeping/Deep sleeping apps*
   (add it to *Never sleeping apps*). The in-app *Background reliability* screen links to these pages.
6. Allow notifications (for duplicate reviews and budget alerts).

## 2. Choose what is monitored
Settings → **Monitored apps**: switch on your banking apps, Google Wallet (on by default) and payment apps.
- **Bank SMS**: enable *Samsung Messages* and enter the bank sender names (e.g. the conversation title of your bank SMS).
  Messages from anyone else are never read.
- Add your **cards** (Settings → Payment cards, last 4 digits only). This improves matching between apps and lets
  MyFinance recognize transfers between your own cards.

## 3. Daily use
- **Dashboard**: today / yesterday / 7 days / month / year, income, net cash flow, budget progress, alerts.
- **Transactions**: search (merchant, amount, notes — Armenian/Russian/English spellings match), filters, sorting.
  Tap a transaction to edit, change category, exclude from totals, merge/separate, link refunds/transfers,
  see its original notifications and full change history.
- **Uncategorized** counter (badge on the Transactions tab). When you set a category you choose the scope:
  *this only*, *past similar*, *future (creates a rule)*, or *all*. You see how many transactions will change first.
- **Duplicate review**: uncertain matches are **not counted** until you decide *Same purchase* or *Different*.
- **Calendar** (Dashboard ▸ calendar icon): daily totals, red = unusually high spending day; tap a day for its transactions.
- **Analytics**: any period incl. custom range, comparison with the previous period, categories, merchants, cards,
  groups, essential vs discretionary, largest transactions, highest days, savings rate. Export **Excel (.xlsx)** or **CSV**.
- **Budgets**: per category, per expense group or overall; monthly/weekly/yearly/custom; alerts at your threshold and when exceeded.
- **Recurring payments**: detected subscriptions/bills with estimated next date (estimates only — nothing is auto-created).
- **Expense groups**: Personal, Family, Children, Car, Household + your own. Each transaction belongs to one group.

## 4. When something isn't recognized
Settings → **Parser diagnostics**:
- *Failures*: notifications that looked financial but couldn't be read (no transaction is created from them).
- *Test*: paste a notification text to see exactly how it is parsed.
- *Custom parsers*: add a regular expression for your bank (named groups `amount`, `currency`, `merchant`, `card`).
Please send examples of unrecognized notifications (with private details masked) so built-in parsers can be added.

## 5. Foreign currencies
Amounts keep their original currency. Add rates in Settings → Exchange rates; conversion uses the latest rate effective
on/before the transaction date. Without a rate, the transaction is shown but excluded from totals (and flagged).

## 6. Backup & moving to a new phone
Settings → Backup: *Save backup file…* (password-encrypted recommended) and *Restore from file…*.
Automatic backups (daily/weekly/monthly) can also be copied to a folder you choose (e.g. Google Drive folder, SD card).
Restore replaces all data only after confirmation, and saves a safety copy of the current data first.

## 7. Optional AI (Gemini)
Off by default. Settings → AI settings. On-device Gemini Nano is used when your phone supports it (no data leaves the phone).
Cloud Gemini requires: enabling it, accepting the data-sharing explanation, entering **your own API key**, and confirming
it belongs to a **paid (billing-enabled)** project. AI only suggests; you accept, edit or reject each suggestion.
Monthly cost limit, daily request limit and token/cost tracking are built in. The Assistant answers common questions
offline even without AI.

## 8. Privacy summary
Data lives only in the app's private database; Android cloud backup/device transfer is disabled for it.
OTP/password/PIN messages are dropped before storage. Only card last-4 digits are stored. Amounts are hidden on the lock
screen in MyFinance notifications. Optional biometric lock. "Delete all data" in Security & privacy.
