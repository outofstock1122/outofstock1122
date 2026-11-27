package am.myfinance.notifications.parser

import am.myfinance.domain.model.ParsedKind
import am.myfinance.domain.model.ParsedTransaction

/**
 * Google Wallet tap-to-pay notifications.
 * Typical shape: title = merchant ("SAS Supermarket"), text = "֏5,500.00 with Visa •••• 1234"
 * (localized: "… с картой Visa •••• 1234", "… Visa •••• 1234 քարտով").
 * Wallet reports the payment at the terminal, so the kind is PURCHASE and the time is the post time.
 */
class GoogleWalletParser : NotificationParser {
    override val id = "google_wallet"
    override val displayName = "Google Wallet"
    override val priority = 100

    override fun canHandle(input: NotificationInput) = input.packageName in PACKAGES

    override fun parse(input: NotificationInput): ParseOutcome {
        val body = input.body
        val amount = TextExtractors.primaryAmount(body) ?: TextExtractors.primaryAmount(input.fullText)
            ?: return if (TextExtractors.detectKind(input.fullText) != null) {
                ParseOutcome.Failed("Google Wallet notification without a recognizable amount", id)
            } else {
                ParseOutcome.NotFinancial("no amount (setup/promo notification)")
            }
        val kind = TextExtractors.detectKind(body)?.takeIf { it != ParsedKind.TRANSFER_OUT } ?: ParsedKind.PURCHASE
        val merchant = TextExtractors.cleanMerchant(input.title)
            ?.takeUnless { it.equals("Google Wallet", true) || it.equals("Google Pay", true) }
            ?: TextExtractors.labelledMerchant(body)
        return ParseOutcome.Parsed(
            ParsedTransaction(
                kind = kind,
                amount = amount.amount,
                currency = amount.currency,
                merchant = merchant,
                cardSuffix = TextExtractors.cardSuffix(body),
                statedTime = null,
                description = body.take(200),
                parserId = id,
                parserConfidence = if (merchant != null) 90 else 70,
            ),
        )
    }

    companion object {
        val PACKAGES = setOf("com.google.android.apps.walletnfcrel", "com.google.android.apps.nbu.paisa.user")
    }
}
