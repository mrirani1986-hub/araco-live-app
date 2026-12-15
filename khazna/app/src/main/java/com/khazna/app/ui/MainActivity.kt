package com.khazna.app.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.khazna.app.ui.screens.*
import com.khazna.app.ui.theme.KhaznaTheme

val LocalActivityOwner = staticCompositionLocalOf<ViewModelStoreOwner> { error("no owner") }

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CompositionLocalProvider(LocalActivityOwner provides this) {
                KhaznaTheme { Root(this) }
            }
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        AppLock.touch()
    }
}

@Composable
fun Root(activity: FragmentActivity) {
    val vm: MainVM = viewModel(viewModelStoreOwner = LocalActivityOwner.current)
    val s by vm.snapshot.collectAsState()
    val err by vm.error.collectAsState()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        val snap = s
        when {
            snap == null -> {}
            !snap.settings.setupDone -> SetupScreen()
            AppLock.locked && snap.settings.hasPin -> LockScreen(activity, snap.settings)
            else -> AppNav()
        }
    }
    if (err != null) AlertDialog(
        onDismissRequest = { vm.error.value = null },
        title = { Text(tr("لم يتم الحفظ", "Not saved")) },
        text = { Text(err!!, style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { TextButton(onClick = { vm.error.value = null }) { Text(tr("حسناً", "OK")) } },
    )
    AutoLockTicker()
}

/** The current navigation controller; used by the screenshot tests to open each screen. */
internal var lastNav: androidx.navigation.NavHostController? = null

@Composable
fun AppNav() {
    val nav = rememberNavController()
    lastNav = nav
    CompositionLocalProvider(LocalNav provides nav) {
        NavHost(nav, startDestination = R.HOME) { routes() }
    }
}

private fun NavGraphBuilder.longArg(name: String) = navArgument(name) { type = NavType.LongType; defaultValue = 0L }
private fun NavGraphBuilder.strArg(name: String) = navArgument(name) { type = NavType.StringType; defaultValue = "" }

fun NavGraphBuilder.routes() {
    composable(R.HOME) { HomeScreen() }
    composable("box/{id}", listOf(longArg("id"))) { BoxDetailScreen(it.arguments!!.getLong("id")) }
    composable("count/open/{id}", listOf(longArg("id"))) { CountScreen(it.arguments!!.getLong("id"), closing = false) }
    composable("count/close/{id}", listOf(longArg("id"))) { CountScreen(it.arguments!!.getLong("id"), closing = true) }
    composable("op/{op}?box={box}&person={person}", listOf(strArg("op"), longArg("box"), longArg("person"))) {
        OperationScreen(it.arguments!!.getString("op")!!, it.arguments!!.getLong("box"), it.arguments!!.getLong("person"))
    }
    composable("settle/{id}", listOf(longArg("id"))) { SettleFloatScreen(it.arguments!!.getLong("id")) }
    composable("voucher/{id}?fresh={fresh}", listOf(longArg("id"), navArgument("fresh") { type = NavType.BoolType; defaultValue = false })) {
        VoucherScreen(it.arguments!!.getLong("id"), it.arguments!!.getBoolean("fresh"))
    }
    composable("vouchers?f={f}", listOf(strArg("f"))) { VouchersScreen(it.arguments!!.getString("f").orEmpty()) }
    composable(R.CUSTOMERS) { CustomersScreen() }
    composable("customer/{id}", listOf(longArg("id"))) { CustomerScreen(it.arguments!!.getLong("id")) }
    composable(R.EMPLOYEES) { EmployeesScreen() }
    composable("employee/{id}", listOf(longArg("id"))) { EmployeeScreen(it.arguments!!.getLong("id")) }
    composable(R.FLOATS) { FloatsScreen() }
    composable(R.REPORTS) { ReportsScreen() }
    composable("report/{kind}?a={a}", listOf(strArg("kind"), strArg("a"))) {
        ReportScreen(it.arguments!!.getString("kind")!!, it.arguments!!.getString("a").orEmpty())
    }
    composable(R.SETTINGS) { SettingsScreen() }
    composable(R.SET_CATEGORIES) { CategoriesScreen() }
    composable(R.SET_BOXES) { BoxesSettingsScreen() }
    composable(R.SET_SECURITY) { SecurityScreen() }
    composable(R.SET_BACKUP) { BackupScreen() }
    composable(R.SET_COMPANY) { CompanyScreen() }
    composable(R.LOG) { ActivityLogScreen() }
}
