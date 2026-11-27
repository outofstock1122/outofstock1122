package am.myfinance.data.repo

import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.data.db.CategorizationRuleEntity
import am.myfinance.data.db.TransactionEntity
import am.myfinance.domain.model.CategorizationRule
import am.myfinance.domain.model.Transaction

fun TransactionEntity.toDomain() = Transaction(
    id = id, amount = Money(amountMinor, CurrencyCode.of(currency)), primaryAmountMinor = primaryAmountMinor,
    conversionRate = conversionRate, merchantId = merchantId, merchantRaw = merchantRaw, description = description,
    occurredAt = occurredAt, timeSource = timeSource, postedAt = postedAt, settledAt = settledAt, createdAt = createdAt,
    updatedAt = updatedAt, categoryId = categoryId, subcategoryId = subcategoryId, categorySource = categorySource,
    categoryRuleId = categoryRuleId, categoryConfidence = categoryConfidence, expenseGroupId = expenseGroupId, cardId = cardId,
    cardSuffix = cardSuffix, type = type, direction = direction, status = status, notes = notes, excluded = excluded,
    dedupStatus = dedupStatus, duplicateOfId = duplicateOfId, origin = origin, refundOfId = refundOfId,
    reversalOfId = reversalOfId, transferPeerId = transferPeerId, recurringId = recurringId, incomplete = incomplete,
    accountingKind = accountingKind,
)

fun CategorizationRuleEntity.toDomain() = CategorizationRule(
    id, name, merchantPattern, matchMode, descriptionContains, minAmountMinor, maxAmountMinor, currency, transactionType,
    cardId, categoryId, subcategoryId, expenseGroupId, priority, active, createdFromCorrection, createdAt,
)
