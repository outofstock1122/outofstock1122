package am.myfinance.app.ui.common

import am.myfinance.core.i18n.tr

import am.myfinance.app.R
import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.time.DateRange
import am.myfinance.core.time.PeriodPreset
import am.myfinance.core.time.RegionalSettings
import am.myfinance.data.db.CategoryEntity
import am.myfinance.data.db.ExpenseGroupEntity
import am.myfinance.data.db.TransactionRow
import am.myfinance.ui.components.CategoryIcons
import am.myfinance.ui.components.IconBadge
import am.myfinance.ui.components.MoneyText
import am.myfinance.ui.theme.FinanceTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

val LocalRegional = compositionLocalOf { RegionalSettings() }

@Composable
fun currency(): CurrencyCode = LocalRegional.current.primaryCurrency

private val categoryRes = mapOf(
    "groceries" to R.string.cat_groceries, "restaurants" to R.string.cat_restaurants, "transportation" to R.string.cat_transportation,
    "fuel" to R.string.cat_fuel, "car_maintenance" to R.string.cat_car_maintenance, "shopping" to R.string.cat_shopping,
    "electronics" to R.string.cat_electronics, "clothing" to R.string.cat_clothing, "family" to R.string.cat_family,
    "children" to R.string.cat_children, "healthcare" to R.string.cat_healthcare, "pharmacy" to R.string.cat_pharmacy,
    "home" to R.string.cat_home, "utilities" to R.string.cat_utilities, "entertainment" to R.string.cat_entertainment,
    "subscriptions" to R.string.cat_subscriptions, "travel" to R.string.cat_travel, "loans_financial" to R.string.cat_loans_financial,
    "transfers" to R.string.cat_transfers, "cash_withdrawals" to R.string.cat_cash_withdrawals, "other" to R.string.cat_other,
    "uncategorized" to R.string.cat_uncategorized,
)
private val groupRes = mapOf("personal" to R.string.grp_personal, "family" to R.string.grp_family, "children" to R.string.grp_children, "car" to R.string.grp_car, "household" to R.string.grp_household)

/** Localized name for system categories unless the user renamed them. */
@Composable
fun categoryLabel(c: CategoryEntity?): String {
    if (c == null) return stringResource(R.string.uncategorized)
    val res = c.systemKey?.let { categoryRes[it] }
    return if (res != null && !c.renamed) stringResource(res) else c.name
}

@Composable
fun categoryLabel(systemKey: String?, fallback: String): String = systemKey?.let { categoryRes[it] }?.let { stringResource(it) } ?: fallback

@Composable
fun groupLabel(g: ExpenseGroupEntity?): String = g?.let { gr -> gr.systemKey?.let { groupRes[it] }?.let { stringResource(it) } ?: gr.name } ?: "—"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, scroll: TopAppBarScrollBehavior? = null, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) } },
        actions = actions,
        scrollBehavior = scroll,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RootTopBar(title: String, scroll: TopAppBarScrollBehavior, subtitle: String? = null, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
    TopAppBar(
        title = {
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        actions = actions, scrollBehavior = scroll,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    )
}

@Composable
fun presetLabel(p: PeriodPreset): String = when (p) {
    PeriodPreset.TODAY -> stringResource(R.string.today)
    PeriodPreset.YESTERDAY -> stringResource(R.string.yesterday)
    PeriodPreset.LAST_7_DAYS -> stringResource(R.string.last_7_days)
    PeriodPreset.LAST_30_DAYS -> stringResource(R.string.last_30_days)
    PeriodPreset.CURRENT_MONTH -> stringResource(R.string.this_month)
    PeriodPreset.PREVIOUS_MONTH -> stringResource(R.string.previous_month)
    PeriodPreset.CURRENT_YEAR -> stringResource(R.string.this_year)
    PeriodPreset.PREVIOUS_YEAR -> stringResource(R.string.previous_year)
    PeriodPreset.CUSTOM -> stringResource(R.string.custom_range)
}

/** Horizontal preset chips + custom date-range picker. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeriodSelector(preset: PeriodPreset, custom: DateRange?, onChange: (PeriodPreset, DateRange?) -> Unit, modifier: Modifier = Modifier, sidePadding: androidx.compose.ui.unit.Dp = 16.dp) {
    var picking by remember { mutableStateOf(false) }
    val rs = LocalRegional.current
    Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = sidePadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PeriodPreset.entries.forEach { p ->
            FilterChip(
                selected = p == preset,
                onClick = { if (p == PeriodPreset.CUSTOM) picking = true else onChange(p, null) },
                label = { Text(if (p == PeriodPreset.CUSTOM && custom != null && preset == PeriodPreset.CUSTOM) "${rs.dateFormatter.format(custom.start)} – ${rs.dateFormatter.format(custom.endInclusive)}" else presetLabel(p)) },
            )
        }
    }
    if (picking) {
        val state = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    val s = state.selectedStartDateMillis; val e = state.selectedEndDateMillis ?: s
                    if (s != null && e != null) onChange(PeriodPreset.CUSTOM, DateRange(utcDate(s), utcDate(e)))
                    picking = false
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DateRangePicker(state, Modifier.weight(1f)) }
    }
}

/** Material date pickers report UTC midnight. */
fun utcDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
fun LocalDate.utcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatePickerButtonDialog(initial: LocalDate, onPicked: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial.utcMillis())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { onPicked(utcDate(it)) }; onDismiss() }) { Text(stringResource(R.string.confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) { DatePicker(state) }
}

/** One transaction in a list. */
@Composable
fun TransactionListItem(t: TransactionRow, onClick: () -> Unit) {
    val rs = LocalRegional.current
    val cur = am.myfinance.core.money.CurrencyCode.of(t.currency)
    val credit = t.direction == "CREDIT"
    val void = t.status in setOf("DECLINED", "CANCELLED", "REVERSED") || t.excluded
    val color = t.categoryColor?.let { Color(it) } ?: MaterialTheme.colorScheme.outline
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(CategoryIcons.of(t.categoryIcon), color, size = 40)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.merchantDisplay ?: t.merchantRaw ?: if (t.type == "EXPENSE") tr("Unknown merchant") else typeLabel(t.type), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = buildList {
                add(rs.formatTime(t.occurredAt))
                add(if (t.categoryRenamed == true) t.categoryName ?: "" else categoryLabel(t.categoryKey, t.categoryName ?: stringResource(R.string.uncategorized)))
                t.cardSuffix?.let { add("•${it}") }
                if (t.sourceCount > 1) add(tr("%1\$s sources", t.sourceCount))
            }.joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val flags = buildList {
                if (t.dedupStatus == "POSSIBLE_DUPLICATE") add(tr("Possible duplicate – not counted"))
                if (t.status == "PENDING") add(tr("Pending"))
                if (void) add(if (t.excluded) tr("Excluded") else statusLabel(t.status))
                if (t.status == "PARTIALLY_REFUNDED") add(tr("Partially refunded"))
                if (t.status == "FULLY_REFUNDED") add(tr("Refunded"))
                if (t.type == "INTERNAL_TRANSFER") add(tr("Internal transfer"))
            }
            if (flags.isNotEmpty()) Text(flags.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = if (t.dedupStatus == "POSSIBLE_DUPLICATE") FinanceTheme.colors.warning else MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            MoneyText(if (credit) t.amountMinor else -t.amountMinor, cur, style = MaterialTheme.typography.bodyLarge, signed = credit, positiveIsIncome = true, strike = void,
                color = if (void) MaterialTheme.colorScheme.outline else null)
            if (t.currency != rs.primaryCurrency.code) {
                Text(t.primaryAmountMinor?.let { am.myfinance.ui.components.formatMinor(it, rs.primaryCurrency) } ?: tr("no rate"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

fun typeLabel(type: String): String = when (type) {
    "EXPENSE" -> tr("Expense"); "INCOME" -> tr("Income"); "REFUND" -> tr("Refund"); "INTERNAL_TRANSFER" -> tr("Internal transfer")
    "EXTERNAL_TRANSFER" -> tr("Transfer"); "LOAN_REPAYMENT" -> tr("Loan repayment"); "CREDIT_CARD_REPAYMENT" -> tr("Credit card repayment")
    "CASH_WITHDRAWAL" -> tr("Cash withdrawal"); "BANK_COMMISSION" -> tr("Bank commission"); "REVERSAL" -> tr("Reversal / cancellation")
    else -> type
}

fun statusLabel(s: String): String = when (s) {
    "PENDING" -> tr("Pending"); "CONFIRMED" -> tr("Confirmed"); "DECLINED" -> tr("Declined"); "CANCELLED" -> tr("Cancelled"); "REVERSED" -> tr("Reversed")
    "PARTIALLY_REFUNDED" -> tr("Partially refunded"); "FULLY_REFUNDED" -> tr("Fully refunded"); else -> s
}

@Composable
fun InfoBanner(text: String, modifier: Modifier = Modifier, color: Color = FinanceTheme.colors.warning) {
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Filled.Warning, null, tint = color)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun copyToClipboard(): (String) -> Unit {
    val ctx = LocalContext.current
    return { s ->
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText(tr("MyFinance"), s))
    }
}
