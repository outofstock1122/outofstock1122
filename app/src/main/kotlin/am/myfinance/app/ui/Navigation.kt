package am.myfinance.app.ui

import am.myfinance.app.R
import am.myfinance.app.ui.screens.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SpaceDashboard
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

private data class Tab(val route: String, val label: Int, val icon: ImageVector)

private val tabs = listOf(
    Tab("dashboard", R.string.nav_dashboard, Icons.Filled.SpaceDashboard),
    Tab("transactions", R.string.nav_transactions, Icons.AutoMirrored.Filled.ReceiptLong),
    Tab("analytics", R.string.nav_analytics, Icons.Filled.Insights),
    Tab("budgets", R.string.nav_budgets, Icons.Filled.AccountBalanceWallet),
    Tab("settings", R.string.nav_settings, Icons.Filled.Settings),
)

fun NavHostController.navigateTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
fun MyFinanceNavHost(startDestination: String, deepLink: String?) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    LaunchedEffect(current) { if (current != null) am.myfinance.app.service.CrashLog.log("screen $current") }
    val badges: BadgeViewModel = hiltViewModel()
    val uncategorized by badges.uncategorized.collectAsStateWithLifecycle()
    LaunchedEffect(deepLink) { if (deepLink != null && startDestination == "dashboard") runCatching { nav.navigate(deepLink) } }

    Scaffold(
        bottomBar = {
            if (current in tabs.map { it.route } || current?.startsWith("transactions") == true) {
                NavigationBar {
                    tabs.forEach { t ->
                        NavigationBarItem(
                            selected = current?.startsWith(t.route) == true,
                            onClick = { nav.navigateTab(t.route) },
                            icon = {
                                if (t.route == "transactions" && uncategorized > 0) BadgedBox(badge = { Badge { Text(if (uncategorized > 99) "99+" else "${uncategorized}") } }) { Icon(t.icon, null) }
                                else Icon(t.icon, null)
                            },
                            label = { am.myfinance.ui.components.AutoSizeText(stringResource(t.label), androidx.compose.material3.MaterialTheme.typography.labelMedium.copy(letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified)) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination, Modifier.padding(bottom = padding.calculateBottomPadding()), enterTransition = { fadeIn() }, exitTransition = { fadeOut() }) {
            composable("onboarding") { OnboardingScreen(onDone = { nav.navigate("dashboard") { popUpTo("onboarding") { inclusive = true } } }, nav = nav) }
            composable("dashboard") { DashboardScreen(nav) }
            composable(
                "transactions?filter={filter}",
                arguments = listOf(navArgument("filter") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { TransactionsScreen(nav, it.arguments?.getString("filter")) }
            composable("analytics") { AnalyticsScreen(nav) }
            composable("budgets") { BudgetsScreen(nav) }
            composable("settings") { SettingsScreen(nav) }
            composable("transaction/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { TransactionDetailScreen(nav, it.arguments!!.getLong("id")) }
            composable("edit?id={id}", arguments = listOf(navArgument("id") { type = NavType.LongType; defaultValue = 0L })) { EditTransactionScreen(nav, it.arguments!!.getLong("id")) }
            composable("calendar") { CalendarScreen(nav) }
            composable("quality") { DataQualityScreen(nav) }
            composable("duplicates") { DuplicateReviewScreen(nav) }
            composable("parsers") { ParserDiagnosticsScreen(nav) }
            composable("sources") { MonitoredAppsScreen(nav) }
            composable("cards") { CardsScreen(nav) }
            composable("categories") { CategoriesScreen(nav) }
            composable("groups") { GroupsScreen(nav) }
            composable("rules") { RulesScreen(nav) }
            composable("merchants") { MerchantsScreen(nav) }
            composable("merchant/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { MerchantDetailScreen(nav, it.arguments!!.getLong("id")) }
            composable("rates") { RatesScreen(nav) }
            composable("recurring") { RecurringScreen(nav) }
            composable("backup") { BackupScreen(nav) }
            composable("security") { SecurityScreen(nav) }
            composable("preferences") { PreferencesScreen(nav) }
            composable("battery") { BatteryGuideScreen(nav) }
            composable("ai") { AiSettingsScreen(nav) }
            composable("assistant") { AssistantScreen(nav) }
            composable("findings") { AiFindingsScreen(nav) }
            composable("about") { AboutScreen(nav) }
        }
    }
}

// Transactions route without argument (bottom bar target)
fun NavHostController.openTransactions(filter: String? = null) = navigate(if (filter == null) "transactions" else "transactions?filter=${filter}")
