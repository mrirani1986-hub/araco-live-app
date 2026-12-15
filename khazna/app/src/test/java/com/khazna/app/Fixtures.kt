package com.khazna.app

import com.khazna.app.data.KhaznaDatabase
import com.khazna.app.domain.CashService
import com.khazna.app.domain.Currency.LBP
import com.khazna.app.domain.Currency.USD
import com.khazna.app.domain.Purchase
import com.khazna.app.ui.Snapshot
import kotlinx.coroutines.flow.first

/** Runs the 13-step scenario from the brief (without assertions) on any database. */
suspend fun runScenario(svc: CashService, db: KhaznaDatabase, closeMain: Boolean = true) {
    val dao = db.dao()
    svc.ensureDefaults()
    svc.putSetting(com.khazna.app.data.Settings.COMPANY_NAME, "شركة الأمانة للتجارة", false)
    svc.putSetting(com.khazna.app.data.Settings.COMPANY_PHONE, "+961 1 234 567", false)
    val boxes = dao.boxes()
    val main = boxes[0].id; val petty = boxes[1].id
    val cat = dao.categories().first().id
    svc.setOpeningBalance("setup-main", main, usd(1000), 10_000_000)
    svc.openSession(main, usd(1000), 10_000_000, null)
    svc.openSession(petty, 0, 0, null)
    val a = svc.addCustomer("زبون أ", "03 111 222")
    val b = svc.addCustomer("زبون ب", null)
    val x = svc.addEmployee("الموظف س", null)
    val y = svc.addEmployee("الموظف ص", null)
    val s1 = svc.receive("k1", main, a, usd(500), USD)
    svc.customerDue("k2-due", b, usd(200), USD, "INV-17")
    svc.receive("k2", main, b, 8_950_000, LBP, creditCurrency = USD, rate = 89_500)
    svc.giveAdvance("k3", main, x, usd(150), USD)
    svc.transfer("k4", main, petty, usd(200), USD)
    svc.pay("k5", petty, "محل الخردوات", cat, usd(45), USD)
    val fv = svc.issueFloat("k6", petty, y, usd(100), USD)
    svc.settleFloat("k7", fv.floatId!!, petty, listOf(Purchase(cat, usd(80), "قطع غيار")))
    svc.repayAdvanceCash("k8", main, x, usd(50), USD)
    svc.deductAdvance("k9", x, usd(40), USD)
    svc.void("k10", s1.id, "مبلغ خاطئ")
    svc.receive("k11", main, a, usd(450), USD)
    svc.exchange("k12", main, USD, usd(100), 8_950_000, 89_500)
    if (closeMain) svc.closeSession(main, usd(1045), 27_900_000, "نقص 5 دولار")
}

suspend fun loadSnapshot(db: KhaznaDatabase, svc: CashService): Snapshot {
    val d = db.dao()
    return Snapshot(
        d.boxesFlow().first(), d.sessionsFlow().first(), d.allVouchersFlow().first(), d.movementsFlow().first(),
        d.partyEntriesFlow().first(), d.expensesFlow().first(), d.floatsFlow().first(), d.customersFlow().first(),
        d.employeesFlow().first(), d.categoriesFlow().first(), svc.settings.flow.first(),
    )
}
