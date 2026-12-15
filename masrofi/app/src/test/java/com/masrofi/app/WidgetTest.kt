package com.masrofi.app

import android.content.Intent
import android.widget.TextView
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.masrofi.app.data.Currency
import com.masrofi.app.data.Expense
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.widget.BalanceWidget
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class WidgetTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<MasrofiApp>()

    private fun setupWithGroceryBudget() = runBlocking {
        app.repo.completeSetup(app.repo.settings.current.copy(salaryAmount = 1000.0, payday = 1))
        val groceries = app.repo.snapshot.filterNotNull().first { it.categories.isNotEmpty() }.categories.first { it.key == "groceries" }
        app.repo.saveCategory(groceries.copy(budget = 100.0, budgetCurrency = Currency.USD))
        app.repo.saveExpense(Expense(amount = 70.0, currency = Currency.USD, categoryId = groceries.id, day = CycleMath.today()))
        app.repo.snapshot.filterNotNull().first { s -> s.expenses.isNotEmpty() && s.categories.any { it.budget != null } }
    }

    @Test fun widgetShowsBalanceAndOpensQuickAdd() {
        val snap = setupWithGroceryBudget()
        // (Robolectric's AppWidgetManager shadow can't re-apply RemoteViews, so inflate them directly.)
        val v = BalanceWidget.buildViews(app, snap).apply(app, null)
        assertEquals("⁦$930⁩", v.findViewById<TextView>(R.id.widget_remaining).text.toString())
        assertTrue(v.findViewById<TextView>(R.id.widget_today).text.contains("$70"))
        // Hidden amounts
        app.repo.settings.update { it.copy(widgetHideAmounts = true) }
        val hidden = BalanceWidget.buildViews(app, snap.copy(settings = app.repo.settings.current)).apply(app, null)
        assertEquals("••••", hidden.findViewById<TextView>(R.id.widget_remaining).text.toString())

        // The "+" intent opens straight into quick-add
        val intent = Intent(app, MainActivity::class.java).setAction(BalanceWidget.ACTION_ADD)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitUntil(5000) { rule.onAllNodesWithText("إضافة مصروف").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("حفظ").assertExists()
        }
    }
}
