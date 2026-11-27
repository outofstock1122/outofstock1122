package am.myfinance.app.ui.screens

import am.myfinance.app.R
import am.myfinance.app.service.PaymentNotificationListener
import am.myfinance.app.ui.common.RootTopBar
import am.myfinance.data.repo.DataQualityRepository
import am.myfinance.data.repo.QualityCounts
import am.myfinance.ui.components.SettingsRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class SettingsHubViewModel @Inject constructor(q: DataQualityRepository) : BaseViewModel() {
    val counts: StateFlow<QualityCounts?> = q.counts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
}

@Composable
private fun Group(title: String, rows: List<@Composable () -> Unit>) {
    am.myfinance.ui.components.ListGroup(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), title = title) {
        rows.forEachIndexed { i, r -> if (i > 0) am.myfinance.ui.components.RowDivider(62); r() }
    }
}

@Composable
fun SettingsScreen(nav: NavHostController, vm: SettingsHubViewModel = hiltViewModel()) {
    val counts by vm.counts.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val access = PaymentNotificationListener.isEnabled(ctx)
    Scaffold(modifier = Modifier.nestedScroll(scroll.nestedScrollConnection), topBar = { RootTopBar(stringResource(R.string.nav_settings), scroll) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Group("Payment detection", listOf(
                    { SettingsRow(Icons.Filled.NotificationsActive, "Monitored apps & notification access", if (access) "Access granted" else "Access OFF — tap to enable", onClick = { nav.navigate("sources") }) },
                    { SettingsRow(Icons.Filled.BatteryChargingFull, "Background reliability (Samsung)", "Battery settings so detection keeps working", onClick = { nav.navigate("battery") }) },
                    { SettingsRow(Icons.Filled.BugReport, "Parser diagnostics & custom parsers", "Recent notifications, failures, test a message", badge = counts?.failedParses, onClick = { nav.navigate("parsers") }) },
                    { SettingsRow(Icons.Filled.FactCheck, stringResource(R.string.data_quality), "Duplicates, refunds, reversals, transfers", badge = counts?.total, onClick = { nav.navigate("quality") }) },
                ))
                Group("Organization", listOf(
                    { SettingsRow(Icons.Filled.Category, "Categories & subcategories", onClick = { nav.navigate("categories") }) },
                    { SettingsRow(Icons.Filled.Rule, "Categorization rules", "Merchant, amount and type rules", onClick = { nav.navigate("rules") }) },
                    { SettingsRow(Icons.Filled.Store, "Merchants", "Names, default categories, notes", onClick = { nav.navigate("merchants") }) },
                    { SettingsRow(Icons.Filled.CreditCard, "Payment cards", "Last 4 digits only", onClick = { nav.navigate("cards") }) },
                    { SettingsRow(Icons.Filled.Groups, "Expense groups", "Personal, family, children, car, household…", onClick = { nav.navigate("groups") }) },
                    { SettingsRow(Icons.Filled.CurrencyExchange, "Currencies & exchange rates", "Explicit rates only", onClick = { nav.navigate("rates") }) },
                    { SettingsRow(Icons.Filled.Repeat, "Recurring payments", onClick = { nav.navigate("recurring") }) },
                ))
                Group("AI (optional)", listOf(
                    { SettingsRow(Icons.Filled.AutoAwesome, "AI settings & privacy", "Disabled by default", onClick = { nav.navigate("ai") }) },
                    { SettingsRow(Icons.Filled.Chat, stringResource(R.string.assistant), "Ask questions about your spending", onClick = { nav.navigate("assistant") }) },
                    { SettingsRow(Icons.Filled.Lightbulb, "AI & audit findings", "Review suggestions", badge = counts?.openAiFindings, onClick = { nav.navigate("findings") }) },
                ))
                Group("Data & security", listOf(
                    { SettingsRow(Icons.Filled.Backup, "Backup, restore & export", onClick = { nav.navigate("backup") }) },
                    { SettingsRow(Icons.Filled.Fingerprint, "Security & privacy", "App lock, data deletion", onClick = { nav.navigate("security") }) },
                    { SettingsRow(Icons.Filled.Tune, "Preferences", "Language, currency, timezone, theme, accounting rules", onClick = { nav.navigate("preferences") }) },
                    { SettingsRow(Icons.Filled.Info, "About & user guide", onClick = { nav.navigate("about") }) },
                ))
            }
        }
    }
}
