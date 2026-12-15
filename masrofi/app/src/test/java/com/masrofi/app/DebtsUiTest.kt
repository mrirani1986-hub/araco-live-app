package com.masrofi.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.masrofi.app.data.Currency
import com.masrofi.app.data.Debt
import com.masrofi.app.data.DebtDirection
import com.masrofi.app.domain.CycleMath
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class DebtsUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<MasrofiApp>()

    private fun scrollUntil(text: String) = rule.waitUntil(10_000) {
        runCatching { rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text, substring = true)) }
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun payInstallmentFromDebtsScreen() {
        val repo = app.repo
        val today = CycleMath.today()
        runBlocking {
            repo.completeSetup(repo.settings.current.copy(salaryAmount = 1000.0, payday = 1))
            repo.snapshot.filterNotNull().first { it.cycles.isNotEmpty() && it.categories.isNotEmpty() }
            repo.saveDebt(Debt(person = "قرض السيارة", direction = DebtDirection.I_OWE, amount = 3000.0, currency = Currency.USD,
                startDay = today - 90, installment = 250.0, installmentDay = LocalDate.ofEpochDay(today).dayOfMonth))
            repo.snapshot.filterNotNull().first { it.debts.isNotEmpty() }
        }
        // Home: the debts card shows the amount due this month.
        scrollUntil("مستحق هذا الشهر")
        rule.onAllNodesWithText("الديون")[0].performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(5000) { rule.onAllNodesWithText("سدّدت دفعة").fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText("سدّدت دفعة") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("حفظ").performClick() // suggested amount: this month's $250, recorded in the balance
        val s = runBlocking { repo.snapshot.filterNotNull().first { it.debtPayments.isNotEmpty() && it.expenses.isNotEmpty() } }
        val st = s.debtStatus(s.debts.single())
        assertEquals(2750.0, st.remaining, 0.001)
        assertEquals(0.0, st.dueThisCycle, 0.001)
        assertEquals(250.0, s.summary(s.current!!).spent, 0.001)
        rule.waitUntil(5000) { rule.onAllNodesWithText("سُدّد", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
}
