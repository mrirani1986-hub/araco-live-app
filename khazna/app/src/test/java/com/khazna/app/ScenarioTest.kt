package com.khazna.app

import com.khazna.app.data.FloatStatus
import com.khazna.app.data.VoucherStatus
import com.khazna.app.domain.Book
import com.khazna.app.domain.Currency.LBP
import com.khazna.app.domain.Currency.USD
import com.khazna.app.domain.Ledger
import com.khazna.app.domain.Purchase
import com.khazna.app.domain.WhereKey
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The full 13-step scenario from the brief, asserted after every step. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ScenarioTest {
    private val env = TestEnv()
    private val svc = env.svc
    private val dao = env.dao

    @After fun tearDown() = env.close()

    private var main = 0L
    private var petty = 0L

    private suspend fun check(step: Int, mainUsd: Long, mainLbp: Long, pettyUsd: Long) {
        assertEquals("step $step main USD", usd(mainUsd), dao.boxBalance(main, USD))
        assertEquals("step $step main LBP", mainLbp, dao.boxBalance(main, LBP))
        assertEquals("step $step petty USD", usd(pettyUsd), dao.boxBalance(petty, USD))
    }

    @Test fun fullScenario() = runBlocking<Unit> {
        svc.ensureDefaults()
        val boxes = dao.boxes()
        main = boxes[0].id; petty = boxes[1].id
        val cat = dao.categories().first().id

        // 0. Open boxes
        svc.setOpeningBalance("setup-main", main, usd(1000), 10_000_000)
        svc.openSession(main, usd(1000), 10_000_000, null)
        svc.openSession(petty, 0, 0, null)
        check(0, 1000, 10_000_000, 0)

        val a = svc.addCustomer("Customer A", null)
        val b = svc.addCustomer("Customer B", null)
        val x = svc.addEmployee("Employee X", null)
        val y = svc.addEmployee("Employee Y", null)

        // 1. Customer A pays $500
        val step1 = svc.receive("k1", main, a, usd(500), USD)
        assertEquals("REC-2026-0001", step1.number)
        check(1, 1500, 10_000_000, 0)

        // 2. Customer B owes $200, pays 8,950,000 LBP at 89,500
        svc.customerDue("k2-due", b, usd(200), USD, "INV-17")
        svc.receive("k2", main, b, 8_950_000, LBP, creditCurrency = USD, rate = 89_500)
        check(2, 1500, 18_950_000, 0)

        // 3. Advance of $150 to employee X
        svc.giveAdvance("k3", main, x, usd(150), USD)
        check(3, 1350, 18_950_000, 0)

        // 4. Transfer $200 to petty cash
        svc.transfer("k4", main, petty, usd(200), USD)
        check(4, 1150, 18_950_000, 200)

        // 5. Petty cash expense $45
        svc.pay("k5", petty, "Shop", cat, usd(45), USD)
        check(5, 1150, 18_950_000, 155)

        // 6. Float of $100 to employee Y from petty cash
        val fv = svc.issueFloat("k6", petty, y, usd(100), USD)
        check(6, 1150, 18_950_000, 55)

        // 7. Float settled: $80 purchases, $20 returned
        svc.settleFloat("k7", fv.floatId!!, petty, listOf(Purchase(cat, usd(80), "parts")))
        check(7, 1150, 18_950_000, 75)

        // 8. Employee X repays $50 in cash
        svc.repayAdvanceCash("k8", main, x, usd(50), USD)
        check(8, 1200, 18_950_000, 75)

        // 9. $40 of X's advance deducted from salary, no cash
        svc.deductAdvance("k9", x, usd(40), USD)
        check(9, 1200, 18_950_000, 75)

        // 10. Void step 1
        val void = svc.void("k10", step1.id, "wrong amount")
        check(10, 700, 18_950_000, 75)
        assertEquals("VOD-2026-0001", void.number)
        assertEquals(VoucherStatus.VOIDED, dao.voucher(step1.id)!!.status)
        assertEquals(void.id, dao.voucher(step1.id)!!.voidedById)
        assertEquals(step1.id, void.voidOfId)

        // 11. Customer A re-entered correctly: $450
        val step11 = svc.receive("k11", main, a, usd(450), USD)
        assertEquals("REC-2026-0003", step11.number) // no gaps: 0001 A, 0002 B, 0003 A again
        check(11, 1150, 18_950_000, 75)

        // 12. Exchange $100 into 8,950,000 LBP
        svc.exchange("k12", main, USD, usd(100), 8_950_000, 89_500)
        check(12, 1050, 27_900_000, 75)

        // 13. Close main safe, counted $1,045 and 27,900,000 LBP
        val close = svc.closeSession(main, usd(1045), 27_900_000, "missing $5")
        check(13, 1045, 27_900_000, 75)

        // ---- expected at the end ----
        assertEquals("shortage", -usd(5), close.diffUsd)
        assertEquals(0L, close.diffLbp)
        val next = svc.openSession(main, usd(1045), 27_900_000, null)
        assertEquals(usd(1045), next.openExpectedUsd)
        assertEquals(27_900_000L, next.openExpectedLbp)

        assertEquals("B owes $100", usd(100), dao.customerBalance(b, USD))
        assertEquals("B owes nothing in LBP", 0L, dao.customerBalance(b, LBP))
        assertEquals("X owes $60", usd(60), dao.advanceBalance(x, USD))
        assertEquals("Y float settled at 0", 0L, dao.floatBalance(fv.floatId!!))
        assertEquals(FloatStatus.SETTLED, dao.floatById(fv.floatId!!)!!.status)

        val book = Book.load(dao)
        assertEquals("expenses = $125", usd(125), Ledger.expenseTotal(book.expenses, USD))
        assertEquals(0L, Ledger.expenseTotal(book.expenses, LBP))

        val w = Ledger.where(book.movements, book.expenses, USD, Long.MIN_VALUE, Long.MAX_VALUE)
        assertEquals(usd(1000), w.opening)
        val ins = w.ins.associate { it.key to it.amount }
        val outs = w.outs.associate { it.key to it.amount }
        assertEquals(mapOf(WhereKey.CUSTOMERS to usd(450), WhereKey.ADVANCE_REPAID to usd(50)), ins)
        assertEquals(
            mapOf(WhereKey.ADVANCES to usd(150), WhereKey.EXPENSES to usd(125), WhereKey.EXCHANGE_OUT to usd(100), WhereKey.DIFF to usd(5)),
            outs,
        )
        assertEquals(usd(1120), w.closing)
        assertEquals(usd(1045) + usd(75), w.closing)
        assertTrue(w.balances)
        assertNull("transfer, float, exchange-in not in USD lines", outs[WhereKey.FLOATS])

        // LBP equation balances too
        val wl = Ledger.where(book.movements, book.expenses, LBP, Long.MIN_VALUE, Long.MAX_VALUE)
        assertTrue(wl.balances)
        assertEquals(27_900_000L, wl.closing)
    }
}
