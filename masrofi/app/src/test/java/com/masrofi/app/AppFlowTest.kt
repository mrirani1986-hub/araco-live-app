package com.masrofi.app

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.masrofi.app.data.BackupManager
import com.masrofi.app.data.CsvExporter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class AppFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun str(id: Int, vararg args: Any) = rule.activity.getString(id, *args)
    private val app get() = ApplicationProvider.getApplicationContext<MasrofiApp>()

    private fun setup() {
        rule.onNode(hasSetTextAction() and hasText(str(R.string.monthly_salary))).performTextInput("1000")
        rule.onNodeWithText(str(R.string.start)).performScrollTo().performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText(str(R.string.remaining_balance)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun fullFlow() {
        // First run: Arabic setup screen
        rule.waitUntil(10_000) { rule.onAllNodesWithText(str(R.string.welcome)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("أهلاً بك في مصروفي", str(R.string.welcome))
        setup()
        rule.onAllNodesWithText("$1,000", substring = true).onFirst().assertIsDisplayed()

        // Quick add: 25 USD groceries (default category)
        rule.onNodeWithContentDescription(str(R.string.add_expense)).performClick()
        rule.waitForIdle()
        rule.onNode(hasText("2") and hasClickAction()).performClick()
        rule.onNode(hasText("5") and hasClickAction()).performClick()
        rule.onNodeWithText(str(R.string.save)).performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("$975", substring = true).fetchSemanticsNodes().isNotEmpty() }

        // Add an LBP expense of 89,500 (= $1)
        rule.onNodeWithContentDescription(str(R.string.add_expense)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.lbp)).performClick()
        rule.onNode(hasText("8") and hasClickAction()).performClick()
        rule.onNode(hasText("9") and hasClickAction()).performClick()
        rule.onNode(hasText("5") and hasClickAction()).performClick()
        rule.onNode(hasText("0") and hasClickAction()).performClick()
        rule.onNode(hasText("0") and hasClickAction()).performClick()
        rule.onNodeWithText("89,500").assertExists()
        rule.onNodeWithText(str(R.string.save)).performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("$974", substring = true).fetchSemanticsNodes().isNotEmpty() }

        // Bills: add + pay
        rule.onNodeWithText(str(R.string.tab_bills)).performClick()
        rule.onNodeWithContentDescription(str(R.string.add_bill)).performClick()
        rule.onNode(hasSetTextAction() and hasText(str(R.string.bill_name))).performTextInput("Generator")
        rule.onNode(hasSetTextAction() and hasText(str(R.string.amount))).performTextInput("50")
        rule.onNodeWithText(str(R.string.save)).performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText(str(R.string.mark_paid)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(str(R.string.mark_paid)).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(5000) { rule.onAllNodesWithText(str(R.string.paid)).fetchSemanticsNodes().isNotEmpty() }

        // Every tab renders
        rule.onNodeWithText(str(R.string.tab_reports)).performClick()
        rule.onNodeWithText(str(R.string.by_category)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.tab_history)).performClick()
        rule.onNode(hasSetTextAction() and hasText(str(R.string.search_notes))).performTextInput("Generator")
        rule.waitForIdle()
        rule.onAllNodesWithText("Generator", substring = true).onFirst().assertExists()
        rule.onNodeWithText(str(R.string.tab_settings)).performClick()
        rule.onNodeWithText(str(R.string.exchange_rate)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.categories)).performClick()
        rule.onNodeWithText(str(R.string.cat_generator)).assertExists()
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText(str(R.string.tab_home)).performClick()
        rule.onAllNodesWithText("$924", substring = true).onFirst().assertIsDisplayed()

        // Data checks: CSV with BOM, backup + restore round trip
        val snap = runBlocking { app.repo.snapshot.filterNotNull().first() }
        assertEquals(3, snap.expenses.size)
        val csv = CsvExporter.export(app, snap, snap.current)
        val bytes = csv.readBytes()
        assertTrue(bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte())
        assertTrue(csv.readText().contains("بقالة"))

        val f = File(app.cacheDir, "b.zip")
        runBlocking {
            BackupManager.backup(app, app.repo, Uri.fromFile(f))
            app.repo.replaceAll(app.repo.dump().copy(expenses = emptyList(), payments = emptyList()))
            assertEquals(0, app.repo.snapshot.filterNotNull().first { it.expenses.isEmpty() }.expenses.size)
            BackupManager.restore(app, app.repo, Uri.fromFile(f))
            val restored = app.repo.snapshot.filterNotNull().first { it.expenses.size == 3 && it.payments.isNotEmpty() }
            assertEquals(1, restored.payments.size)
        }
    }
}

class TestApp : MasrofiApp() {
    // Robolectric keeps SQLite files/connections between tests in one JVM: use a new database each time.
    override fun databaseName() = "test-${System.nanoTime()}.db"

    override fun onCreate() {
        // LocaleHelper sets the JVM default locale; reset it so one test's language can't leak into the next.
        java.util.Locale.setDefault(java.util.Locale.US)
        WorkManagerTestInitHelper.initializeTestWorkManager(this)
        super.onCreate()
    }
}
