package com.masrofi.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.masrofi.app.MainActivity
import com.masrofi.app.R
import com.masrofi.app.ui.add.ExpenseEditorScreen
import com.masrofi.app.ui.bills.BillsScreen
import com.masrofi.app.ui.history.HistoryScreen
import com.masrofi.app.ui.home.HomeScreen
import com.masrofi.app.ui.lock.LockScreen
import com.masrofi.app.ui.reports.ReportsScreen
import com.masrofi.app.ui.settings.CategoriesScreen
import com.masrofi.app.ui.settings.SettingsScreen
import com.masrofi.app.ui.setup.SetupScreen

private data class Tab(val route: String, val label: Int, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", R.string.tab_home, Icons.Default.Home),
    Tab("bills", R.string.tab_bills, Icons.AutoMirrored.Filled.ReceiptLong),
    Tab("reports", R.string.tab_reports, Icons.Default.BarChart),
    Tab("history", R.string.tab_history, Icons.Default.History),
    Tab("settings", R.string.tab_settings, Icons.Default.Settings),
)

object Routes {
    fun expense(id: Long = 0) = "expense?id=$id"
    const val CATEGORIES = "categories"
    const val RECURRING_INCOME = "recurring_income"
    const val GOALS = "goals"
    const val DEBTS = "debts"
}

@Composable
fun AppRoot(activity: MainActivity, vm: MainViewModel = viewModel()) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val locked by activity.locked
    val s = snap
    when {
        s == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        !s.settings.onboarded -> SetupScreen(vm, onLanguageChanged = { activity.recreate() })
        locked && s.settings.lockEnabled -> LockScreen(activity, s.settings, onUnlocked = { activity.locked.value = false })
        else -> MainNav(vm, activity)
    }
}

@Composable
private fun MainNav(vm: MainViewModel, activity: MainActivity) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val showBar = tabs.any { it.route == route }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val openAdd by activity.openAdd
    // Wait until the NavHost has set its graph (first back stack entry) before navigating.
    LaunchedEffect(openAdd, entry != null) {
        if (openAdd && entry != null) {
            activity.openAdd.value = false
            nav.navigate(Routes.expense()) { launchSingleTop = true }
        }
    }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    Scaffold(
        contentWindowInsets = WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(vm.snackbar) },
        bottomBar = {
            if (showBar) NavigationBar {
                tabs.forEach { t ->
                    NavigationBarItem(
                        selected = route == t.route,
                        onClick = {
                            nav.navigate(t.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(t.icon, null) },
                        label = { Text(stringResource(t.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        },
    ) { pad ->
        NavHost(nav, startDestination = "home", modifier = Modifier.padding(pad)) {
            composable("home") { HomeScreen(vm, nav) }
            composable("bills") { BillsScreen(vm) }
            composable("reports") { ReportsScreen(vm) }
            composable("history") { HistoryScreen(vm, nav) }
            composable("settings") { SettingsScreen(vm, nav, onLanguageChanged = { activity.recreate() }) }
            composable(Routes.CATEGORIES) { CategoriesScreen(vm, nav) }
            composable(Routes.RECURRING_INCOME) { com.masrofi.app.ui.plans.RecurringIncomeScreen(vm, nav) }
            composable(Routes.GOALS) { com.masrofi.app.ui.plans.GoalsScreen(vm, nav) }
            composable(Routes.DEBTS) { com.masrofi.app.ui.plans.DebtsScreen(vm, nav) }
            composable(
                "expense?id={id}",
                arguments = listOf(navArgument("id") { type = NavType.LongType; defaultValue = 0L }),
            ) { ExpenseEditorScreen(vm, onClose = { nav.popBackStack() }) }
        }
    }
}
