package com.masrofi.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.masrofi.app.data.Bill
import com.masrofi.app.data.Currency
import com.masrofi.app.util.Pin
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w411dp-h891dp-xxhdpi")
class LockAndEnglishTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun englishLockedAppUnlocksWithPin() {
        val app = ApplicationProvider.getApplicationContext<MasrofiApp>()
        val salt = Pin.newSalt()
        app.repo.settings.update { it.copy(language = "en", lockEnabled = true, pinSalt = salt, pinHash = Pin.hash("2468", salt)) }
        runBlocking {
            app.repo.completeSetup(app.repo.settings.current.copy(salaryAmount = 50_000_000.0, salaryCurrency = Currency.LBP, payday = 25))
            app.repo.saveBill(Bill(name = "EDL", amount = 1_500_000.0, currency = Currency.LBP, categoryId = 2, dueDay = 3))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.waitForIdle()
            rule.onNodeWithText("Enter your PIN").assertIsDisplayed()
            listOf("2", "4", "6", "8").forEach { d -> rule.onNode(hasText(d) and hasClickAction()).performClick() }
            rule.waitUntil(5000) { rule.onAllNodesWithText("Remaining balance").fetchSemanticsNodes().isNotEmpty() }
            // 50,000,000 LBP salary at 89,500 → $558.66 main, LBP shown underneath
            rule.onAllNodesWithText("$558.66", substring = true).onFirst().assertIsDisplayed()
            rule.onAllNodesWithText("50,000,000 LBP", substring = true).onFirst().assertIsDisplayed()
            rule.onNodeWithText("Unpaid bills: 1").assertIsDisplayed()
            rule.onNodeWithText("Bills").performClick()
            rule.onNodeWithText("EDL").assertIsDisplayed()
            rule.onNodeWithText("Reports").performClick()
            rule.onNodeWithText("By category").assertIsDisplayed()
        }
    }
}
