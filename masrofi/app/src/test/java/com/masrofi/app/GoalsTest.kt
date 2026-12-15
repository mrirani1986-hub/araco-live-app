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
class GoalsTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<MasrofiApp>()
    private val repo get() = app.repo

    private fun snap(cond: (Snapshot) -> Boolean): Snapshot = runBlocking { repo.snapshot.filterNotNull().first(cond) }

    private fun onboard() = runBlocking {
        repo.completeSetup(repo.settings.current.copy(salaryAmount = 1000.0, payday = 1))
        snap { it.settings.onboarded && it.cycles.isNotEmpty() }
    }

    private fun scrollUntil(text: String) = rule.waitUntil(10_000) {
        runCatching { rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text, substring = true)) }
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun goals_depositFromHomeAndBackup() {
        onboard()
        runBlocking { repo.saveGoal(SavingsGoal(name = "سيارة", emoji = "🚗", target = 1000.0, currency = Currency.USD)) }
        snap { it.goals.isNotEmpty() }
        rule.waitForIdle()
        // Home shows the goals card; open the goals screen from it.
        scrollUntil("سيارة")
        rule.onNodeWithText("أهداف الادخار").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(5000) { rule.onAllNodesWithText("إيداع").fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText("إيداع") and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextReplacement("250")
        rule.onAllNodes(hasText("إيداع") and hasClickAction())[1].performClick() // dialog confirm
        val s = snap { it.deposits.isNotEmpty() }
        assertEquals(250.0, s.deposits.single().amount, 0.0)
        assertEquals(750.0, s.summary(s.current!!).remaining, 0.001)
        rule.waitUntil(5000) { rule.onAllNodesWithText("25%").fetchSemanticsNodes().isNotEmpty() }

        // Backup / restore keeps goals and deposits.
        val f = File(app.cacheDir, "g.zip")
        runBlocking {
            repo.saveRecurringIncome(RecurringIncome(name = "Rent", amount = 1.0, currency = Currency.USD, dayOfMonth = 28, autoAdd = false))
            BackupManager.backup(app, repo, Uri.fromFile(f))
            repo.replaceAll(repo.dump().copy(goals = emptyList(), deposits = emptyList(), recurringIncomes = emptyList()))
            snap { it.goals.isEmpty() }
            BackupManager.restore(app, repo, Uri.fromFile(f))
            val r = snap { it.goals.isNotEmpty() && it.deposits.isNotEmpty() && it.recurringIncomes.isNotEmpty() }
            assertEquals("🚗", r.goals.single().emoji)
            assertEquals(250.0, r.goalStatuses().single().saved, 0.001)
            assertEquals("Rent", r.recurringIncomes.single().name)
        }
        // Deleting a goal returns its deposits to the balance.
        runBlocking {
            val deps = repo.deleteGoal(snap { it.goals.isNotEmpty() }.goals.single())
            assertEquals(1, deps.size)
            val after = snap { it.deposits.isEmpty() }
            assertEquals(1000.0, after.summary(after.current!!).remaining, 0.001)
        }
    }
}
