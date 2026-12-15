package com.masrofi.app

import android.Manifest
import android.app.NotificationManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.masrofi.app.data.BackupManager
import com.masrofi.app.data.Bill
import com.masrofi.app.data.Currency
import com.masrofi.app.data.Debt
import com.masrofi.app.data.DebtDirection
import com.masrofi.app.data.SavingsDeposit
import com.masrofi.app.data.SavingsGoal
import com.masrofi.app.domain.CycleMath
import com.masrofi.app.domain.Snapshot
import com.masrofi.app.notify.BillReminderWorker
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
class DebtTest {
    private val app get() = ApplicationProvider.getApplicationContext<MasrofiApp>()
    private val repo get() = app.repo
    private fun snap(cond: (Snapshot) -> Boolean): Snapshot = runBlocking { repo.snapshot.filterNotNull().first(cond) }

    private fun onboard() = runBlocking {
        repo.completeSetup(repo.settings.current.copy(salaryAmount = 1000.0, payday = 1))
        snap { it.settings.onboarded && it.cycles.isNotEmpty() && it.categories.isNotEmpty() }
    }

    @Test fun borrowRepayEditDeleteUndo() = runBlocking {
        onboard()
        val today = CycleMath.today()
        // Borrowed $600 now: income enters the balance.
        val id = repo.saveDebt(Debt(person = "Ali", direction = DebtDirection.I_OWE, amount = 600.0, currency = Currency.USD, startDay = today), "Loan from Ali")
        var s = snap { st -> st.debts.isNotEmpty() && st.incomes.any { it.note == "Loan from Ali" } }
        val debt = s.debts.single { it.id == id }
        assertEquals(1600.0, s.summary(s.current!!).income, 0.001)

        // Repay $100, recorded: an expense in the "debts" category.
        repo.addDebtPayment(debt, 100.0, Currency.USD, today, record = true, note = "Repaid Ali")
        s = snap { it.debtPayments.isNotEmpty() && it.expenses.isNotEmpty() }
        val exp = s.expenses.single()
        assertEquals("debts", s.category(exp.categoryId)!!.key)
        assertEquals(500.0, s.debtStatus(debt).remaining, 0.001)

        // Editing that expense (now a real UPDATE) keeps the link and changes what was paid.
        repo.saveExpense(exp.copy(amount = 150.0))
        s = snap { st -> st.expenses.single().amount == 150.0 }
        assertEquals(1, s.debtPayments.size)
        assertEquals(450.0, s.debtStatus(debt).remaining, 0.001)

        // Deleting the expense removes the payment; undo brings both back.
        val removed = repo.deleteExpense(s.expenses.single())
        s = snap { it.expenses.isEmpty() && it.debtPayments.isEmpty() }
        assertEquals(600.0, s.debtStatus(debt).remaining, 0.001)
        repo.restoreExpense(exp.copy(amount = 150.0), removed)
        s = snap { it.debtPayments.isNotEmpty() && it.expenses.isNotEmpty() }
        assertEquals(450.0, s.debtStatus(debt).remaining, 0.001)

        // A payment not recorded in the balance, then removing it from the debt.
        repo.addDebtPayment(debt, 50.0, Currency.USD, today, record = false, note = "")
        s = snap { it.debtPayments.size == 2 }
        assertEquals(1, s.expenses.size)
        repo.deleteDebtPayment(s.debtPayments.single { it.expenseId != null })
        s = snap { it.debtPayments.size == 1 && it.expenses.isEmpty() }
        assertEquals(550.0, s.debtStatus(debt).remaining, 0.001)

        // Deleting the debt keeps balance entries; undo restores its payments.
        val pays = repo.deleteDebt(debt)
        s = snap { it.debts.isEmpty() }
        assertTrue(s.incomes.any { it.note == "Loan from Ali" })
        repo.restoreDebt(debt, pays)
        s = snap { it.debts.isNotEmpty() && it.debtPayments.isNotEmpty() }
        assertEquals(550.0, s.debtStatus(s.debts.single()).remaining, 0.001)

        // Backup / restore round trip.
        val f = File(app.cacheDir, "d.zip")
        BackupManager.backup(app, repo, Uri.fromFile(f))
        repo.replaceAll(repo.dump().copy(debts = emptyList(), debtPayments = emptyList()))
        snap { it.debts.isEmpty() }
        BackupManager.restore(app, repo, Uri.fromFile(f))
        s = snap { it.debts.isNotEmpty() && it.debtPayments.isNotEmpty() }
        assertEquals("Ali", s.debts.single().person)
        assertEquals(550.0, s.debtStatus(s.debts.single()).remaining, 0.001)
    }

    /** Editing a parent row must not cascade-delete its children (REPLACE used to do that). */
    @Test fun editingKeepsChildren() = runBlocking {
        onboard()
        val today = CycleMath.today()
        val goalId = repo.saveGoal(SavingsGoal(name = "Car", target = 1000.0, currency = Currency.USD))
        repo.saveDeposit(SavingsDeposit(goalId = goalId, amount = 100.0, currency = Currency.USD, day = today))
        var s = snap { it.deposits.isNotEmpty() }
        repo.saveGoal(s.goals.single().copy(name = "New car"))
        s = snap { it.goals.single().name == "New car" }
        assertEquals(1, s.deposits.size)

        val cat = s.categories.first().id
        repo.saveBill(Bill(name = "Net", amount = 20.0, currency = Currency.USD, categoryId = cat, dueDay = 5))
        s = snap { it.bills.isNotEmpty() }
        repo.payBill(s.bills.single(), s.current!!.cycle.id)
        s = snap { it.payments.isNotEmpty() }
        repo.saveBill(s.bills.single().copy(amount = 25.0))
        s = snap { it.bills.single().amount == 25.0 }
        assertEquals(1, s.payments.size)

        val debtId = repo.saveDebt(Debt(person = "X", direction = DebtDirection.OWED_TO_ME, amount = 50.0, currency = Currency.USD, startDay = today))
        repo.addDebtPayment(snap { it.debts.isNotEmpty() }.debts.single(), 10.0, Currency.USD, today, true, "p")
        s = snap { it.debtPayments.isNotEmpty() }
        repo.saveDebt(s.debts.single { it.id == debtId }.copy(person = "Y"))
        s = snap { it.debts.single().person == "Y" }
        assertEquals(1, s.debtPayments.size)
        // Editing the linked income keeps the payment too.
        val inc = s.incomes.single { it.id == s.debtPayments.single().incomeId }
        repo.saveIncome(inc.copy(amount = 20.0))
        s = snap { st -> st.incomes.any { it.id == inc.id && it.amount == 20.0 } }
        assertEquals(30.0, s.debtStatus(s.debts.single()).remaining, 0.001)
    }

    @Test fun remindersForDueAndOverdueDebts() = runBlocking {
        onboard()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val today = CycleMath.today()
        val dom = LocalDate.ofEpochDay(today).dayOfMonth
        repo.saveDebt(Debt(person = "البنك", direction = DebtDirection.I_OWE, amount = 2000.0, currency = Currency.USD, startDay = today - 60,
            installment = 150.0, installmentDay = dom))
        repo.saveDebt(Debt(person = "سامي", direction = DebtDirection.OWED_TO_ME, amount = 80.0, currency = Currency.USD, startDay = today - 30,
            dueDate = today - 7))
        repo.saveDebt(Debt(person = "Quiet", direction = DebtDirection.I_OWE, amount = 10.0, currency = Currency.USD, startDay = today - 30,
            dueDate = today, reminders = false))
        snap { it.debts.size == 3 }
        val result = TestListenableWorkerBuilder<BillReminderWorker>(app).build().doWork()
        assertTrue(result is ListenableWorker.Result.Success)
        val texts = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
            .map { it.extras.getCharSequence("android.text").toString() }
        assertEquals(texts.toString(), 2, texts.size)
        assertNotNull(texts.firstOrNull { it.contains("البنك") && it.contains("$150") && it.contains("اليوم") })
        assertNotNull(texts.firstOrNull { it.contains("سامي") && it.contains("$80") })
        // Not repeated the same day.
        TestListenableWorkerBuilder<BillReminderWorker>(app).build().doWork()
        assertEquals(2, shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.size)
    }
}
