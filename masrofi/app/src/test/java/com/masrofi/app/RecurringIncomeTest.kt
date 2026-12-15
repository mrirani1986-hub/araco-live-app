package com.masrofi.app

import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.masrofi.app.data.BackupManager
import com.masrofi.app.data.Currency
import com.masrofi.app.data.RecurringIncome
import com.masrofi.app.data.SavingsGoal
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.domain.Snapshot
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class RecurringIncomeTest {
    private val app get() = ApplicationProvider.getApplicationContext<MasrofiApp>()
    private val repo get() = app.repo

    private fun snap(cond: (Snapshot) -> Boolean): Snapshot = runBlocking { repo.snapshot.filterNotNull().first(cond) }

    private fun onboard() = runBlocking {
        repo.completeSetup(repo.settings.current.copy(salaryAmount = 1000.0, payday = 1))
        snap { it.settings.onboarded && it.cycles.isNotEmpty() }
    }

    @Test fun recurringIncome_autoAddOncePerCycle() = runBlocking {
        onboard()
        val today = CycleMath.today()
        val dom = LocalDate.ofEpochDay(today).dayOfMonth
        // Due today, auto: added right away and only once.
        repo.saveRecurringIncome(RecurringIncome(name = "Shop rent", amount = 300.0, currency = Currency.USD, dayOfMonth = dom))
        var s = snap { st -> st.incomes.any { it.recurringId != null } }
        val ri = s.recurringIncomes.single()
        assertEquals(today, s.incomes.single { it.recurringId == ri.id }.day)
        assertEquals(0, repo.applyRecurringIncomes())

        // Deleting the auto entry sticks for this cycle.
        repo.deleteIncome(s.incomes.single { it.recurringId == ri.id })
        assertEquals(0, repo.applyRecurringIncomes())
        s = snap { st -> st.incomes.none { it.recurringId != null } }
        assertEquals(listOf(ri.id), s.pendingRecurring().map { it.id })

        // Manual "received" fills it in.
        repo.receiveRecurring(s.recurringIncomes.single())
        s = snap { st -> st.incomes.any { it.recurringId == ri.id } }
        assertEquals(emptyList<RecurringIncome>(), s.pendingRecurring())

        // A manual-only income isn't added automatically; one created after its day isn't back-filled.
        repo.saveRecurringIncome(RecurringIncome(name = "Manual", amount = 50.0, currency = Currency.USD, dayOfMonth = dom, autoAdd = false))
        if (dom > 1) repo.saveRecurringIncome(RecurringIncome(name = "Late", amount = 70.0, currency = Currency.USD, dayOfMonth = dom - 1))
        assertEquals(0, repo.applyRecurringIncomes())
        s = snap { st -> st.recurringIncomes.size == (if (dom > 1) 3 else 2) }
        assertEquals(1, s.incomes.count { it.recurringId != null })

        // Next cycle: the auto one comes back by itself on its day (cycle starting today).
        repo.startNewCycle(LocalDate.ofEpochDay(today).plusDays(1), 0.0, Currency.USD, null)
        assertEquals(0, repo.applyRecurringIncomes(today)) // not its day yet in the new cycle
        // Deleting the template keeps past entries as plain extra income.
        repo.deleteRecurringIncome(ri)
        s = snap { st -> st.recurringIncomes.none { it.id == ri.id } && st.incomes.none { it.recurringId == ri.id } }
        assertEquals(1, s.incomes.count { it.note == "Shop rent" })
        assertNull(s.incomes.single { it.note == "Shop rent" }.recurringId)
    }
}
