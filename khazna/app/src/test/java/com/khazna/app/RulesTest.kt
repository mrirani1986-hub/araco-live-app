package com.khazna.app

import com.khazna.app.data.VoucherType
import com.khazna.app.domain.Currency.LBP
import com.khazna.app.domain.Currency.USD
import com.khazna.app.domain.KhaznaException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RulesTest {
    private val env = TestEnv()
    private val svc = env.svc
    private val dao = env.dao
    private var main = 0L
    private var petty = 0L

    @Before fun setUp() = runBlocking<Unit> {
        svc.ensureDefaults()
        main = dao.boxes()[0].id; petty = dao.boxes()[1].id
        svc.setOpeningBalance("setup", main, usd(1000), 5_000_000)
        svc.openSession(main, usd(1000), 5_000_000, null)
    }

    @After fun tearDown() = env.close()

    private inline fun <reified T : KhaznaException> expect(block: () -> Unit): T {
        try { block() } catch (e: KhaznaException) {
            if (e is T) return e
            fail("expected ${T::class.simpleName} but got ${e::class.simpleName}")
        }
        fail("expected ${T::class.simpleName}")
        throw IllegalStateException()
    }

    @Test fun payingMoreThanTheBoxHoldsIsBlockedAndSavesNothing() = runBlocking<Unit> {
        val before = dao.voucherCount()
        val e = expect<KhaznaException.InsufficientFunds> { runBlocking { svc.pay("p1", main, "x", null, usd(1001), USD) } }
        assertEquals(usd(1000), e.available)
        assertEquals(before, dao.voucherCount())
        assertEquals(usd(1000), dao.boxBalance(main, USD))
        // numbering has no gap: the next payment is still 0001
        assertEquals("PAY-2026-0001", svc.pay("p2", main, "x", null, usd(1000), USD).number)
        assertEquals(0L, dao.boxBalance(main, USD))
        // LBP is checked separately from USD
        expect<KhaznaException.InsufficientFunds> { runBlocking { svc.pay("p3", main, "x", null, 5_000_001, LBP) } }
    }

    @Test fun savingIntoAClosedBoxIsBlocked() = runBlocking<Unit> {
        expect<KhaznaException.BoxClosed> { runBlocking { svc.receive("r1", petty, null, usd(10), USD, payer = "x") } }
        // transfer into a closed box is blocked too, and nothing leaves the open one
        expect<KhaznaException.BoxClosed> { runBlocking { svc.transfer("t1", main, petty, usd(10), USD) } }
        assertEquals(usd(1000), dao.boxBalance(main, USD))
        svc.closeSession(main, usd(1000), 5_000_000, null)
        expect<KhaznaException.BoxClosed> { runBlocking { svc.pay("p1", main, "x", null, usd(1), USD) } }
        assertEquals(1, dao.voucherCount()) // only the opening voucher
    }

    @Test fun doubleTapOnSaveCreatesOneRecord() = runBlocking<Unit> {
        val v1 = svc.receive("same-key", main, null, usd(50), USD, payer = "x")
        val v2 = svc.receive("same-key", main, null, usd(50), USD, payer = "x")
        assertEquals(v1.id, v2.id)
        assertEquals(usd(1050), dao.boxBalance(main, USD))
        // two simultaneous taps
        val results = listOf(
            async { svc.pay("tap", main, "x", null, usd(10), USD) },
            async { svc.pay("tap", main, "x", null, usd(10), USD) },
        ).awaitAll()
        assertEquals(results[0].id, results[1].id)
        assertEquals(usd(1040), dao.boxBalance(main, USD))
    }

    @Test fun voidingTheSameVoucherTwiceIsBlocked() = runBlocking<Unit> {
        val v = svc.pay("p", main, "x", null, usd(30), USD)
        svc.void("v1", v.id, "mistake")
        assertEquals(usd(1000), dao.boxBalance(main, USD))
        expect<KhaznaException.AlreadyVoided> { runBlocking { svc.void("v2", v.id, "again") } }
        assertEquals(usd(1000), dao.boxBalance(main, USD))
        // a void itself cannot be voided
        val vod = dao.voucher(dao.voucher(v.id)!!.voidedById!!)!!
        expect<KhaznaException.NotVoidable> { runBlocking { svc.void("v3", vod.id, "x") } }
        expect<KhaznaException.ReasonRequired> {
            runBlocking { svc.void("v4", svc.pay("p2", main, "x", null, usd(1), USD).id, "  ") }
        }
    }

    @Test fun changingTheRateNeverChangesOldRecords() = runBlocking<Unit> {
        val c = svc.addCustomer("C", null)
        svc.customerDue("d", c, usd(200), USD, null)
        val r1 = svc.receive("r1", main, c, 8_950_000, LBP, creditCurrency = USD) // default 89,500
        assertEquals(89_500L, r1.rate)
        assertEquals(usd(100), dao.customerBalance(c, USD))

        expect<KhaznaException.ManagerPinRequired> { runBlocking { svc.setRate(100_000, managerOk = false) } }
        svc.setRate(100_000, managerOk = true)

        assertEquals(89_500L, dao.voucher(r1.id)!!.rate)
        assertEquals(usd(100), dao.customerBalance(c, USD))
        assertEquals(8_950_000L + 5_000_000L, dao.boxBalance(main, LBP))
        val r2 = svc.receive("r2", main, c, 5_000_000, LBP, creditCurrency = USD)
        assertEquals(100_000L, r2.rate)
        assertEquals(usd(50), dao.customerBalance(c, USD))
        // voiding the old receipt reverses at ITS rate, not today's
        svc.void("v", r1.id, "test")
        assertEquals(usd(150), dao.customerBalance(c, USD))
    }

    @Test fun closingWithDifferenceNeedsNoteAndNextDayOpensWithCount() = runBlocking<Unit> {
        expect<KhaznaException.ReasonRequired> { runBlocking { svc.closeSession(main, usd(990), 5_000_000, " ") } }
        val r = svc.closeSession(main, usd(1010), 4_999_000, "counted twice")
        assertEquals(usd(10), r.diffUsd)
        assertEquals(-1_000L, r.diffLbp)
        assertEquals(VoucherType.ADJUSTMENT, r.adjustment!!.type)
        assertEquals(usd(1010), dao.boxBalance(main, USD))
        val s = svc.openSession(main, usd(1010), 4_999_000, null)
        assertEquals(usd(1010), s.openExpectedUsd)
        // one open session per box
        expect<KhaznaException.SessionAlreadyOpen> { runBlocking { svc.openSession(main, usd(1010), 4_999_000, null) } }
    }

    @Test fun openingDifferenceNeedsReasonAndIsPosted() = runBlocking<Unit> {
        svc.closeSession(main, usd(1000), 5_000_000, null)
        expect<KhaznaException.ReasonRequired> { runBlocking { svc.openSession(main, usd(999), 5_000_000, null) } }
        svc.openSession(main, usd(999), 5_000_000, "torn note")
        assertEquals(usd(999), dao.boxBalance(main, USD))
    }

    @Test fun reopenNeedsManagerAndIsLogged() = runBlocking<Unit> {
        val r = svc.closeSession(main, usd(1000), 5_000_000, null)
        expect<KhaznaException.ManagerPinRequired> { runBlocking { svc.reopenSession(r.session.id, "late receipt", false) } }
        svc.reopenSession(r.session.id, "late receipt", true)
        svc.receive("late", main, null, usd(5), USD, payer = "x")
        assertTrue(dao.log().any { it.action == "REOPEN" && it.details.contains("late receipt") })
        val r2 = svc.closeSession(main, usd(1005), 5_000_000, null)
        assertEquals(0L, r2.diffUsd)
    }

    @Test fun voidFromClosedDayNeedsManagerPin() = runBlocking<Unit> {
        val v = svc.pay("p", main, "x", null, usd(30), USD)
        svc.closeSession(main, usd(970), 5_000_000, null)
        svc.openSession(main, usd(970), 5_000_000, null)
        expect<KhaznaException.ManagerPinRequired> { runBlocking { svc.void("v", v.id, "late fix") } }
        svc.void("v", v.id, "late fix", managerOk = true)
        assertEquals(usd(1000), dao.boxBalance(main, USD))
    }

    @Test fun advanceLimitNeedsManagerAndRepayCannotExceedDebt() = runBlocking<Unit> {
        val e = svc.addEmployee("E", null, limitUsd = usd(100))
        svc.giveAdvance("a1", main, e, usd(80), USD)
        expect<KhaznaException.AdvanceLimitExceeded> { runBlocking { svc.giveAdvance("a2", main, e, usd(30), USD) } }
        svc.giveAdvance("a2", main, e, usd(30), USD, managerOk = true)
        assertEquals(usd(110), dao.advanceBalance(e, USD))
        expect<KhaznaException.MoreThanOwed> { runBlocking { svc.repayAdvanceCash("r", main, e, usd(111), USD) } }
        expect<KhaznaException.MoreThanOwed> { runBlocking { svc.deductAdvance("d", e, usd(111), USD) } }
    }

    @Test fun salaryWithDeductionOnlyNetLeavesTheBox() = runBlocking<Unit> {
        val e = svc.addEmployee("E", null)
        svc.giveAdvance("a1", main, e, usd(100), USD)
        svc.paySalary("s", main, e, usd(500), USD, usd(40), null)
        assertEquals(usd(1000 - 100 - 460), dao.boxBalance(main, USD))
        assertEquals(usd(60), dao.advanceBalance(e, USD))
    }

    @Test fun floatOverspendPaysTheDifference() = runBlocking<Unit> {
        val e = svc.addEmployee("E", null)
        val f = svc.issueFloat("f", main, e, usd(100), USD)
        svc.settleFloat("s", f.floatId!!, null, listOf(com.khazna.app.domain.Purchase(null, usd(70)), com.khazna.app.domain.Purchase(null, usd(50))))
        assertEquals(usd(1000 - 120), dao.boxBalance(main, USD))
        assertEquals(0L, dao.floatBalance(f.floatId!!))
        // voiding the issue of a settled float is refused; voiding the settlement re-opens it
        expect<KhaznaException.Message> { runBlocking { svc.void("v1", f.id, "x") } }
        val settle = dao.vouchers().first { it.type == VoucherType.FLOAT_SETTLE }
        svc.void("v2", settle.id, "wrong lines")
        assertEquals(usd(100), dao.floatBalance(f.floatId!!))
        assertFalse(dao.floatById(f.floatId!!)!!.settledAt != null)
    }

    @Test fun everyOperationIsLogged() = runBlocking<Unit> {
        svc.pay("p", main, "x", null, usd(1), USD)
        val log = dao.log()
        assertTrue(log.any { it.action == "CREATE" && it.details.startsWith("PAY-2026-0001") })
        assertTrue(log.any { it.action == "OPEN" })
    }
}
