package am.myfinance.ui.components

import am.myfinance.core.i18n.tr

import am.myfinance.core.money.CurrencyCode
import am.myfinance.core.money.Money
import am.myfinance.core.money.MoneyFormatter
import am.myfinance.ui.theme.FinanceTheme
import am.myfinance.ui.theme.MoneyStyle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

fun formatMinor(minor: Long, currency: CurrencyCode): String = MoneyFormatter.format(Money(minor, currency))

@Composable
fun MoneyText(
    minor: Long, currency: CurrencyCode, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyLarge,
    signed: Boolean = false, positiveIsIncome: Boolean = false, color: Color? = null, strike: Boolean = false,
) {
    val text = if (signed && minor > 0) "+" + formatMinor(minor, currency) else formatMinor(minor, currency)
    val c = color ?: when {
        positiveIsIncome && minor > 0 -> FinanceTheme.colors.income
        else -> MaterialTheme.colorScheme.onSurface
    }
    Text(
        text, modifier = modifier, color = c, maxLines = 1,
        style = style.merge(MoneyStyle).let { if (strike) it.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough) else it },
    )
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier, title: String? = null, action: String? = null, onAction: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp), content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        val noSidePadding = contentPadding.calculateStartPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) == 0.dp
        Column(Modifier.padding(contentPadding)) {
            if (title != null) {
                Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).padding(horizontal = if (noSidePadding) 16.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (action != null && onAction != null) {
                        Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(6.dp))
                    }
                }
            }
            content()
        }
    }
}

@Composable
fun StatTile(label: String, minor: Long, currency: CurrencyCode, modifier: Modifier = Modifier, sub: String? = null, emphasize: Boolean = false, onClick: (() -> Unit)? = null, income: Boolean = false, icon: ImageVector? = null) {
    Card(
        modifier = modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = if (emphasize) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest),
        border = if (emphasize) null else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) { Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp)) }
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(2.dp))
            MoneyText(minor, currency, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = if (income) FinanceTheme.colors.income else null)
            if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** A titled white group with hairline dividers between children — the main list container. */
@Composable
fun ListGroup(modifier: Modifier = Modifier, title: String? = null, action: String? = null, onAction: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (title != null) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (am.myfinance.core.i18n.I18n.language() == "hy") title else title.uppercase(), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (action != null && onAction != null) Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) { Column(content = content) }
    }
}

/** Inset divider for list rows (aligned after the leading icon). */
@Composable
fun RowDivider(startInset: Int = 68) = androidx.compose.material3.HorizontalDivider(Modifier.padding(start = startInset.dp), thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

@Composable
fun BudgetBar(spent: Long, limit: Long, modifier: Modifier = Modifier, warnPercent: Int = 80) {
    val fraction = if (limit <= 0) 0f else (spent.toFloat() / limit).coerceIn(0f, 1f)
    val anim by animateFloatAsState(fraction, tween(700), label = "budget")
    val pct = if (limit <= 0) 0 else (spent * 100 / limit).toInt()
    val color = when {
        spent > limit -> FinanceTheme.colors.danger
        pct >= warnPercent -> FinanceTheme.colors.warning
        else -> MaterialTheme.colorScheme.primary
    }
    LinearProgressIndicator(
        progress = { anim }, modifier = modifier.fillMaxWidth().height(10.dp).clip(CircleShape),
        color = color, trackColor = MaterialTheme.colorScheme.surfaceVariant, strokeCap = StrokeCap.Round, drawStopIndicator = {},
    )
}

@Composable
fun IconBadge(icon: ImageVector, color: Color, modifier: Modifier = Modifier, size: Int = 40) {
    Box(modifier.size(size.dp).clip(CircleShape).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = color, modifier = Modifier.size((size * 0.52).dp))
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, message: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        IconBadge(icon, MaterialTheme.colorScheme.primary, size = 64)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        action?.invoke()
    }
}

@Composable
fun AlertRow(icon: ImageVector, text: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = color, modifier = Modifier.size(17.dp)) }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(16.dp))
    }
}

@Composable
fun SettingsRow(icon: ImageVector, title: String, subtitle: String? = null, badge: Int? = null, onClick: () -> Unit, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, MaterialTheme.colorScheme.primary, size = 32)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (badge != null && badge > 0) CountBadge(badge)
        trailing?.invoke(this)
    }
}

@Composable
fun CountBadge(count: Int, color: Color = MaterialTheme.colorScheme.error) {
    Box(Modifier.clip(CircleShape).background(color).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(if (count > 999) "999+" else count.toString(), color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun ConfirmDialog(title: String, message: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = false) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirm, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

/** Maps category icon keys (stored in DB) to Material icons. */
object CategoryIcons {
    private val map: Map<String, ImageVector> = mapOf(
        "shopping_cart" to Icons.Filled.ShoppingCart, "restaurant" to Icons.Filled.Restaurant, "directions_bus" to Icons.Filled.DirectionsBus,
        "local_gas_station" to Icons.Filled.LocalGasStation, "build" to Icons.Filled.Build, "shopping_bag" to Icons.Filled.ShoppingBag,
        "devices" to Icons.Filled.Devices, "checkroom" to Icons.Filled.Checkroom, "family_restroom" to Icons.Filled.FamilyRestroom,
        "child_care" to Icons.Filled.ChildCare, "medical_services" to Icons.Filled.MedicalServices, "medication" to Icons.Filled.Medication,
        "home" to Icons.Filled.Home, "bolt" to Icons.Filled.Bolt, "theaters" to Icons.Filled.Theaters, "subscriptions" to Icons.Filled.Subscriptions,
        "flight" to Icons.Filled.Flight, "account_balance" to Icons.Filled.AccountBalance, "swap_horiz" to Icons.Filled.SwapHoriz,
        "local_atm" to Icons.Filled.LocalAtm, "more_horiz" to Icons.Filled.MoreHoriz, "help_outline" to Icons.Filled.HelpOutline,
        "pets" to Icons.Filled.Pets, "school" to Icons.Filled.School, "sports" to Icons.Filled.SportsSoccer, "gift" to Icons.Filled.CardGiftcard,
        "category" to Icons.Filled.Category, "savings" to Icons.Filled.Savings, "work" to Icons.Filled.Work, "spa" to Icons.Filled.Spa,
    )
    val keys: List<String> get() = map.keys.toList()
    fun of(key: String?): ImageVector = map[key] ?: Icons.Filled.Category
}

/** Single-line text that shrinks its font until it fits (long Armenian/Russian labels). */
@Composable
fun AutoSizeText(text: String, style: TextStyle, modifier: Modifier = Modifier, minSize: Float = 8f) {
    var size by androidx.compose.runtime.remember(text) { androidx.compose.runtime.mutableFloatStateOf(style.fontSize.value) }
    var ready by androidx.compose.runtime.remember(text) { androidx.compose.runtime.mutableStateOf(false) }
    Text(
        text, modifier.then(Modifier.drawWithContent { if (ready) drawContent() }), maxLines = 1, softWrap = false,
        style = style.copy(fontSize = androidx.compose.ui.unit.TextUnit(size, androidx.compose.ui.unit.TextUnitType.Sp)),
        onTextLayout = { r -> if (r.didOverflowWidth && size > minSize) size -= 0.5f else ready = true },
    )
}
