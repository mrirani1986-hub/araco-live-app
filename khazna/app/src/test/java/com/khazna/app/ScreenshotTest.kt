package com.khazna.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.khazna.app.data.Settings
import com.khazna.app.ui.AppLock
import com.khazna.app.ui.MainActivity
import com.khazna.app.ui.R
import com.khazna.app.ui.lastNav
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real screens (Arabic, RTL) with the scenario data, for visual review without an
 * emulator. Images go to build/khazna-out/screens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = KhaznaApp::class, qualifiers = "ar-w400dp-h860dp-xhdpi")
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val dir = File(System.getProperty("user.dir"), "build/khazna-out/screens").apply { mkdirs() }

    private fun shot(name: String) {
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(File(dir, "$name.png").path)
    }

    private fun go(route: String, name: String) {
        rule.runOnUiThread { lastNav!!.navigate(route) }
        shot(name)
        rule.runOnUiThread { lastNav!!.popBackStack() }
    }

    @Test fun screens() {
        shot("00-setup")
        val app = KhaznaApp.of(rule.activity)
        runBlocking {
            runScenario(app.svc, app.db, closeMain = false)
            app.svc.putSetting(Settings.SETUP_DONE, "1", false)
        }
        AppLock.unlock()
        shot("01-home")
        checkNotNull(lastNav)
        val dao = app.db.dao()
        val (boxes, customers, employees, vouchers) = runBlocking { listOf(dao.boxes(), dao.customers(), dao.employees(), dao.vouchers()) }
        val main = (boxes as List<com.khazna.app.data.BoxEntity>)[0].id
        @Suppress("UNCHECKED_CAST") val vs = vouchers as List<com.khazna.app.data.VoucherEntity>
        go(R.op("receipt"), "02-receipt")
        go(R.op("payment"), "03-payment")
        go(R.op("advance"), "04-advance")
        go(R.op("transfer"), "05-transfer")
        go(R.op("exchange"), "06-exchange")
        go(R.box(main), "07-box-main")
        go(R.close(main), "08-close-count")
        go(R.voucher(vs.first { it.number == "REC-2026-0001" }.id), "09-voucher-voided")
        go(R.vouchers(), "10-vouchers")
        go(R.CUSTOMERS, "11-customers")
        go(R.customer((customers as List<com.khazna.app.data.CustomerEntity>).first { it.name == "زبون ب" }.id), "12-customer-statement")
        go(R.employee((employees as List<com.khazna.app.data.EmployeeEntity>).first { it.name == "الموظف س" }.id), "13-employee")
        go(R.FLOATS, "14-floats")
        go(R.REPORTS, "15-reports")
        go(R.report("where"), "16-report-where")
        go(R.report("daily"), "17-report-daily")
        go(R.SETTINGS, "18-settings")
        go(R.SET_BACKUP, "19-backup")
        go(R.SET_SECURITY, "20-security")
        go(R.LOG, "21-log")
    }
}
