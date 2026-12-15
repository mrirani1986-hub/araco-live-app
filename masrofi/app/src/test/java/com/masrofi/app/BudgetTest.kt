package com.masrofi.app

import android.content.Intent
import android.widget.TextView
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToNode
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
class BudgetTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<MasrofiApp>()

    private fun setupWithGroceryBudget() = runBlocking {
        app.repo.completeSetup(app.repo.settings.current.copy(salaryAmount = 1000.0, payday = 1))
        val groceries = app.repo.snapshot.filterNotNull().first { it.categories.isNotEmpty() }.categories.first { it.key == "groceries" }
        app.repo.saveCategory(groceries.copy(budget = 100.0, budgetCurrency = Currency.USD))
        app.repo.saveExpense(Expense(amount = 70.0, currency = Currency.USD, categoryId = groceries.id, day = CycleMath.today()))
        app.repo.snapshot.filterNotNull().first { s -> s.expenses.isNotEmpty() && s.categories.any { it.budget != null } }
    }

    /** Home is a lazy list: keep scrolling towards [text] until it is composed (data loads asynchronously). */
    /** Home is a lazy list: keep scrolling towards [text] until it is composed (data loads asynchronously). */
    private fun scrollUntil(text: String) = rule.waitUntil(10_000) {
        runCatching { rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text, substring = true)) }
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun budgetCardAndOverBudgetWarning() {
        setupWithGroceryBudget()
        run {
            rule.waitForIdle()
            scrollUntil("الميزانيات")
            rule.onAllNodesWithText("$70", substring = true)[0].assertExists()
            // Add $40 of groceries -> $110 of $100: warning snackbar
            rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("إضافة مصروف"))[0].performClick()
            rule.waitForIdle()
            rule.onNode(hasText("4") and hasClickAction()).performClick()
            rule.onNode(hasText("0") and hasClickAction()).performClick()
            rule.onNodeWithText("حفظ").performClick()
            rule.waitUntil(5000) { rule.onAllNodesWithText("تجاوزت ميزانية", substring = true).fetchSemanticsNodes().isNotEmpty() }
            scrollUntil("تجاوزت الميزانية بـ")
        }
    }

}
