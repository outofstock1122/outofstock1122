package am.myfinance.app.ui.screens

import kotlinx.coroutines.launch
import am.myfinance.core.i18n.tr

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
    val shareScope = androidx.compose.runtime.rememberCoroutineScope()
    Scaffold(modifier = Modifier.nestedScroll(scroll.nestedScrollConnection), topBar = { RootTopBar(stringResource(R.string.nav_settings), scroll) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Group(tr("Payment detection"), listOf(
                    { SettingsRow(Icons.Filled.NotificationsActive, tr("Monitored apps & notification access"), if (access) tr("Access granted") else tr("Access OFF — tap to enable"), onClick = { nav.navigate("sources") }) },
                    { SettingsRow(Icons.Filled.BatteryChargingFull, tr("Background reliability (Samsung)"), tr("Battery settings so detection keeps working"), onClick = { nav.navigate("battery") }) },
                    { SettingsRow(Icons.Filled.BugReport, tr("Parser diagnostics & custom parsers"), tr("Recent notifications, failures, test a message"), badge = counts?.failedParses, onClick = { nav.navigate("parsers") }) },
                    { SettingsRow(Icons.Filled.Share, tr("Send diagnostic report"), tr("App log, crashes and freezes — for the developer. No transaction texts."), onClick = { shareScope.launch { runCatching { am.myfinance.app.service.CrashLog.share(ctx, tr("Send diagnostic report")) } } }) },
                    { SettingsRow(Icons.Filled.FactCheck, stringResource(R.string.data_quality), tr("Duplicates, refunds, reversals, transfers"), badge = counts?.total, onClick = { nav.navigate("quality") }) },
                ))
                Group(tr("Organization"), listOf(
                    { SettingsRow(Icons.Filled.Category, tr("Categories & subcategories"), onClick = { nav.navigate("categories") }) },
                    { SettingsRow(Icons.Filled.Rule, tr("Categorization rules"), tr("Merchant, amount and type rules"), onClick = { nav.navigate("rules") }) },
                    { SettingsRow(Icons.Filled.Store, tr("Merchants"), tr("Names, default categories, notes"), onClick = { nav.navigate("merchants") }) },
                    { SettingsRow(Icons.Filled.CreditCard, tr("Payment cards"), tr("Last 4 digits only"), onClick = { nav.navigate("cards") }) },
                    { SettingsRow(Icons.Filled.Groups, tr("Expense groups"), tr("Personal, family, children, car, household…"), onClick = { nav.navigate("groups") }) },
                    { SettingsRow(Icons.Filled.CurrencyExchange, tr("Currencies & exchange rates"), tr("Explicit rates only"), onClick = { nav.navigate("rates") }) },
                    { SettingsRow(Icons.Filled.Repeat, tr("Recurring payments"), onClick = { nav.navigate("recurring") }) },
                ))
                Group(tr("AI (optional)"), listOf(
                    { SettingsRow(Icons.Filled.AutoAwesome, tr("AI settings & privacy"), tr("Disabled by default"), onClick = { nav.navigate("ai") }) },
                    { SettingsRow(Icons.Filled.Chat, stringResource(R.string.assistant), tr("Ask questions about your spending"), onClick = { nav.navigate("assistant") }) },
                    { SettingsRow(Icons.Filled.Lightbulb, tr("AI & audit findings"), tr("Review suggestions"), badge = counts?.openAiFindings, onClick = { nav.navigate("findings") }) },
                ))
                Group(tr("Data & security"), listOf(
                    { SettingsRow(Icons.Filled.Backup, tr("Backup, restore & export"), onClick = { nav.navigate("backup") }) },
                    { SettingsRow(Icons.Filled.Fingerprint, tr("Security & privacy"), tr("App lock, data deletion"), onClick = { nav.navigate("security") }) },
                    { SettingsRow(Icons.Filled.Tune, tr("Preferences"), tr("Language, currency, timezone, theme, accounting rules"), onClick = { nav.navigate("preferences") }) },
                    { SettingsRow(Icons.Filled.Info, tr("About & user guide"), onClick = { nav.navigate("about") }) },
                ))
            }
        }
    }
}
