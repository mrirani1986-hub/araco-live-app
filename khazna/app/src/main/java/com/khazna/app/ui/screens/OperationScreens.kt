package com.khazna.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.khazna.app.data.BoxEntity
import com.khazna.app.data.BoxKind
import com.khazna.app.data.CustomerEntity
import com.khazna.app.data.EmployeeEntity
import com.khazna.app.data.VoucherEntity
import com.khazna.app.domain.Currency
import com.khazna.app.domain.Ledger
import com.khazna.app.domain.Money
import com.khazna.app.domain.Purchase
import com.khazna.app.ui.*
import com.khazna.app.ui.components.*
import kotlinx.coroutines.launch
import java.util.UUID

private fun opTitle(op: String) = when (op) {
    "receipt" -> Lang.t("سند قبض", "Receipt")
    "payment" -> Lang.t("سند صرف", "Payment")
    "advance" -> Lang.t("سلفة موظف", "Employee advance")
    "repay" -> Lang.t("سداد سلفة نقداً", "Advance repaid in cash")
    "deduct" -> Lang.t("خصم سلفة من الراتب", "Deduct advance from salary")
    "salary" -> Lang.t("دفع راتب مع خصم سلفة", "Salary with deduction")
    "float" -> Lang.t("عهدة عمل", "Work float")
    "transfer" -> Lang.t("تحويل بين الصناديق", "Transfer between boxes")
    "topup" -> Lang.t("تغذية النثرية", "Top up petty cash")
    "exchange" -> Lang.t("صرف عملة", "Currency exchange")
    "bank" -> Lang.t("إيداع في البنك", "Bank deposit")
    "handover" -> Lang.t("تسليم للإدارة", "Handover to owner")
    "due" -> Lang.t("مبلغ مستحق على زبون", "Amount due from customer")
    else -> op
}

@Composable
fun OperationScreen(op: String, boxArg: Long, personArg: Long) {
    val nav = LocalNav.current
    val vm = mainVM()
    val s = snapshotOrNull() ?: return
    val busy by vm.busy.collectAsState()
    val scope = rememberCoroutineScope()

    val requestKey = rememberSaveable { UUID.randomUUID().toString() }
    var raw by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf(Currency.USD) }
    val defaultBox = remember {
        when {
            boxArg != 0L && op != "topup" -> boxArg
            else -> (s.mainBox?.takeIf { s.isOpen(it.id) } ?: s.openBoxes.firstOrNull() ?: s.mainBox)?.id ?: 0L
        }
    }
    var boxId by rememberSaveable { mutableLongStateOf(defaultBox) }
    var toBoxId by rememberSaveable { mutableLongStateOf(if (op == "topup") (if (boxArg != 0L) boxArg else s.pettyBoxes.firstOrNull()?.id ?: 0L) else 0L) }
    var customerId by rememberSaveable { mutableLongStateOf(if (op in listOf("receipt", "due")) personArg else 0L) }
    var employeeId by rememberSaveable { mutableLongStateOf(if (op in listOf("advance", "repay", "deduct", "salary", "float")) personArg else 0L) }
    var creditCur by rememberSaveable { mutableStateOf<Currency?>(null) }
    var rateText by rememberSaveable { mutableStateOf(s.settings.rate.toString()) }
    var toAmountText by rememberSaveable { mutableStateOf("") }
    var toAmountEdited by rememberSaveable { mutableStateOf(false) }
    var deductionText by rememberSaveable { mutableStateOf("") }
    var payee by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableLongStateOf(0L) }
    var description by rememberSaveable { mutableStateOf("") }
    var invoiceRef by rememberSaveable { mutableStateOf("") }
    var photo by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var askManager by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    // top-up: prefill the exact amount needed to reach the target
    LaunchedEffect(toBoxId) {
        if (op == "topup" && raw.isEmpty()) {
            val petty = s.box(toBoxId)
            if (petty != null) {
                val need = Ledger.topUpSuggestion(petty.pettyTargetUsd, s.balance(petty.id).usd)
                if (need > 0) raw = Money.number(need, Currency.USD).replace(",", "").removeSuffix(".00")
            }
        }
    }

    val amount = Money.parse(raw, currency) ?: 0L
    val rate = rateText.toLongOrNull() ?: 0L
    val customer = s.customer(customerId)
    val employee = s.employee(employeeId)
    val box = s.box(boxId)
    val usesBox = op !in listOf("deduct", "due")
    val otherCur = if (currency == Currency.USD) Currency.LBP else Currency.USD

    // receipt: credit the customer in the currency they owe in, converting at the saved rate
    val custBal = customer?.let { s.customerBal[it.id] } ?: com.khazna.app.domain.Pair2.ZERO
    val effectiveCredit = creditCur ?: when {
        customer == null -> currency
        custBal[currency] > 0 -> currency
        custBal[otherCur] > 0 -> otherCur
        else -> currency
    }
    val credited = if (rate > 0) Money.convert(amount, currency, effectiveCredit, rate) else 0L
    // exchange: computed "to" amount unless the cashier typed one
    val computedTo = if (rate > 0) Money.convert(amount, currency, otherCur, rate) else 0L
    val toAmount = if (toAmountEdited) Money.parse(toAmountText, otherCur) ?: 0L else computedTo
    val deduction = Money.parse(deductionText, currency) ?: 0L
    val advOwed = employee?.let { s.advanceBal[it.id]?.get(currency) } ?: 0L
    val limit = employee?.let { if (currency == Currency.USD) it.advanceLimitUsd else it.advanceLimitLbp } ?: 0L
    val overLimit = op == "advance" && limit > 0 && advOwed + amount > limit

    val cashOut = when (op) {
        "payment", "advance", "float", "transfer", "topup", "bank", "handover", "exchange" -> amount
        "salary" -> amount - deduction
        else -> 0L
    }
    val boxBal = box?.let { s.balance(it.id)[currency] } ?: 0L
    val cashIn = if (op in listOf("receipt", "repay")) amount else 0L

    fun validate(): String? = when {
        amount <= 0 -> Lang.t("أدخل المبلغ.", "Enter the amount.")
        usesBox && box == null -> Lang.t("اختر الصندوق.", "Choose a box.")
        usesBox && !s.isOpen(boxId) -> Lang.t("الصندوق \"${box?.displayName()}\" مقفل. افتحه أولاً من الشاشة الرئيسية.", "\"${box?.displayName()}\" is closed. Open it first from the home screen.")
        op in listOf("transfer", "topup") && s.box(toBoxId) == null -> Lang.t("اختر الصندوق المستلم.", "Choose the receiving box.")
        op in listOf("transfer", "topup") && toBoxId == boxId -> Lang.t("اختر صندوقين مختلفين.", "Choose two different boxes.")
        op in listOf("transfer", "topup") && !s.isOpen(toBoxId) -> Lang.t("الصندوق المستلم مقفل. افتحه أولاً.", "The receiving box is closed. Open it first.")
        op in listOf("advance", "repay", "deduct", "salary", "float") && employee == null -> Lang.t("اختر الموظف.", "Choose the employee.")
        op == "due" && customer == null -> Lang.t("اختر الزبون.", "Choose the customer.")
        op == "payment" && payee.isBlank() && categoryId == 0L -> Lang.t("اكتب لمن دُفع المبلغ أو اختر فئة.", "Write who was paid or choose a category.")
        op == "receipt" && customer == null && payee.isBlank() -> Lang.t("اختر الزبون أو اكتب اسم الدافع.", "Choose a customer or write the payer's name.")
        op in listOf("repay", "deduct") && amount > advOwed -> Lang.t("المبلغ أكبر من المتبقي على الموظف (${Fmt.money(advOwed, currency)}).", "More than the employee owes (${Fmt.money(advOwed, currency)}).")
        op == "salary" && (deduction > amount || deduction > advOwed) -> Lang.t("الخصم أكبر من الراتب أو من السلفة المتبقية (${Fmt.money(advOwed, currency)}).", "Deduction exceeds salary or outstanding advance (${Fmt.money(advOwed, currency)}).")
        (op == "exchange" || (op == "receipt" && effectiveCredit != currency)) && rate <= 0 -> Lang.t("أدخل سعر صرف صحيح.", "Enter a valid rate.")
        op == "exchange" && toAmount <= 0 -> Lang.t("أدخل المبلغ المستلم.", "Enter the amount received.")
        usesBox && cashOut > boxBal -> Lang.t("الرصيد غير كافٍ. المتوفر في \"${box?.displayName()}\": ${Fmt.money(boxBal, currency)}.", "Not enough cash. Available in \"${box?.displayName()}\": ${Fmt.money(boxBal, currency)}.")
        else -> null
    }

    fun onSaved(v: VoucherEntity) { confirm = false; nav.popBackStack(); nav.navigate(R.voucher(v.id, fresh = true)) }

    fun save(managerOk: Boolean) {
        val desc = description.ifBlank { null }
        vm.run(::onSaved) {
            when (op) {
                "receipt" -> receive(requestKey, boxId, customer?.id, amount, currency, effectiveCredit, if (effectiveCredit != currency) rate else null,
                    payer = if (customer == null) payee else null, description = desc, photoPath = photo)
                "payment" -> pay(requestKey, boxId, payee.ifBlank { null }, categoryId.takeIf { it != 0L }, amount, currency, desc, photo)
                "advance" -> giveAdvance(requestKey, boxId, employeeId, amount, currency, desc, managerOk)
                "repay" -> repayAdvanceCash(requestKey, boxId, employeeId, amount, currency, desc)
                "deduct" -> deductAdvance(requestKey, employeeId, amount, currency, desc)
                "salary" -> paySalary(requestKey, boxId, employeeId, amount, currency, deduction, s.salaryCategoryId, desc)
                "float" -> issueFloat(requestKey, boxId, employeeId, amount, currency, desc)
                "transfer", "topup" -> transfer(requestKey, boxId, toBoxId, amount, currency, desc ?: if (op == "topup") "تغذية النثرية" else null)
                "exchange" -> exchange(requestKey, boxId, currency, amount, toAmount, rate, desc)
                "bank" -> bankDeposit(requestKey, boxId, amount, currency, payee, desc, photo)
                "handover" -> handover(requestKey, boxId, amount, currency, payee, desc)
                "due" -> customerDue(requestKey, customerId, amount, currency, invoiceRef, desc)
                else -> error("unknown op")
            }
        }
    }

    Scaffold(
        topBar = { KTopBar(opTitle(op), onBack = { nav.popBackStack() }) },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.padding(16.dp)) {
                    if (problem != null) Text(problem!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp))
                    PrimaryButton(tr("حفظ", "Save"), { problem = validate(); if (problem == null) confirm = true }, enabled = !busy, icon = Icons.Filled.Check)
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            AmountDisplay(raw, currency, if (op == "topup") null else ({ c -> currency = c; raw = ""; toAmountEdited = false }),
                label = when (op) { "salary" -> tr("الراتب الإجمالي", "Gross salary"); "exchange" -> tr("المبلغ المصروف (يخرج)", "Amount given (out)"); else -> tr("المبلغ", "Amount") })
            AmountKeypad(raw, currency, { raw = it; problem = null })

            // ---- who ----
            when (op) {
                "receipt", "due" -> {
                    PersonPicker(s.recentCustomers, customer, { it.name }, { c: CustomerEntity -> customerId = if (customerId == c.id) 0L else c.id; creditCur = null },
                        label = tr("الزبون", "Customer"), onAdd = { name -> vm.run({ id: Long -> customerId = id }) { addCustomer(name, null) } },
                        subtitle = { c -> s.customerBal[c.id]?.let { b -> if (b.usd != 0L) Fmt.money(b.usd, Currency.USD) else if (b.lbp != 0L) Fmt.money(b.lbp, Currency.LBP) else null } })
                    if (op == "receipt" && customer == null) OutlinedTextField(payee, { payee = it }, label = { Text(tr("أو اسم الدافع (بدون حساب)", "Or payer name (no account)")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (op == "receipt" && customer != null) {
                        SectionCard(tr("حساب الزبون", "Customer account")) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tr("يُقيَّد على الحساب بـ", "Credit the account in"), modifier = Modifier.weight(1f))
                                CurrencyToggle(effectiveCredit, { creditCur = it })
                            }
                            if (effectiveCredit != currency) {
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(rateText, { v -> if (v.all(Char::isDigit) && v.length < 9) rateText = v }, label = { Text(tr("سعر الصرف (ليرة لكل دولار)", "Rate (LBP per USD)")) },
                                    singleLine = true, modifier = Modifier.fillMaxWidth())
                                LabeledRow(tr("المبلغ المقيّد", "Amount credited")) { MoneyText(credited, effectiveCredit) }
                            }
                            LabeledRow(tr("الرصيد قبل", "Balance before")) { BalanceCell(custBal) }
                            val after = if (effectiveCredit == Currency.USD) custBal.copy(usd = custBal.usd - credited) else custBal.copy(lbp = custBal.lbp - credited)
                            LabeledRow(tr("الرصيد بعد", "Balance after")) { BalanceCell(after) }
                        }
                    }
                    if (op == "due") OutlinedTextField(invoiceRef, { invoiceRef = it }, label = { Text(tr("رقم الفاتورة", "Invoice number")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                "advance", "repay", "deduct", "salary", "float" -> {
                    val list = if (op in listOf("repay", "deduct", "salary")) s.recentEmployees.sortedByDescending { (s.advanceBal[it.id]?.get(currency) ?: 0L) > 0 } else s.recentEmployees
                    PersonPicker(list, employee, { it.name }, { e: EmployeeEntity -> employeeId = if (employeeId == e.id) 0L else e.id },
                        label = tr("الموظف", "Employee"), onAdd = { name -> vm.run({ id: Long -> employeeId = id }) { addEmployee(name, null) } },
                        subtitle = { e -> s.advanceBal[e.id]?.get(currency)?.takeIf { it != 0L }?.let { Lang.t("سلفة ", "adv ") + Fmt.money(it, currency) } })
                    if (employee != null && op != "float") SectionCard {
                        LabeledRow(tr("السلفة المتبقية", "Outstanding advance")) { MoneyText(advOwed, currency) }
                        if (limit > 0) LabeledRow(tr("الحد المسموح", "Limit")) { MoneyText(limit, currency) }
                        if (overLimit) InfoBanner(tr("هذه السلفة تتجاوز الحد. سيُطلب رمز المدير.", "This goes over the limit. The manager PIN will be needed."), warn = true)
                    }
                    if (op == "salary") {
                        AmountField(deductionText, { deductionText = it }, currency, tr("الخصم من السلفة", "Deduction from advance"))
                        LabeledRow(tr("الصافي الذي يخرج من الصندوق", "Net paid from the box")) { MoneyText(amount - deduction, currency, style = MaterialTheme.typography.titleLarge) }
                    }
                }
                "payment" -> {
                    Text(tr("الفئة", "Category"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ChoiceChips(s.categories.filter { it.active }, s.category(categoryId), { it.name }, { c -> categoryId = if (categoryId == c.id) 0L else c.id })
                    OutlinedTextField(payee, { payee = it }, label = { Text(tr("المدفوع له (مورد أو اسم)", "Paid to (supplier or name)")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (payee.isBlank() && s.recentPayees.isNotEmpty()) ChoiceChips(s.recentPayees.take(6), null, { it }, { payee = it })
                }
                "bank", "handover" -> OutlinedTextField(payee, { payee = it }, label = { Text(if (op == "bank") tr("اسم البنك / رقم الحساب", "Bank / account") else tr("المستلم", "Received by")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                "exchange" -> SectionCard(tr("ما تستلمه", "What you receive")) {
                    OutlinedTextField(rateText, { v -> if (v.all(Char::isDigit) && v.length < 9) { rateText = v; toAmountEdited = false } }, label = { Text(tr("سعر الصرف (ليرة لكل دولار)", "Rate (LBP per USD)")) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    AmountField(if (toAmountEdited) toAmountText else if (computedTo > 0) Money.number(computedTo, otherCur).replace(",", "") else "",
                        { toAmountText = it; toAmountEdited = true }, otherCur, tr("المبلغ المستلم (يدخل)", "Amount received (in)"))
                }
            }

            // ---- where ----
            if (usesBox) {
                Text(if (op in listOf("transfer", "topup")) tr("من صندوق", "From box") else tr("الصندوق", "Box"),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BoxChips(s, boxId) { boxId = it }
                if (box != null) Text(tr("المتوفر: ", "Available: ") + Fmt.money(boxBal, currency) +
                    if (cashOut + cashIn > 0) tr("  ·  بعد العملية: ", "  ·  after: ") + Fmt.money(boxBal - cashOut + cashIn, currency) else "",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (op in listOf("transfer", "topup")) {
                Text(tr("إلى صندوق", "To box"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BoxChips(s, toBoxId, exclude = boxId, onlyPetty = op == "topup") { toBoxId = it }
            }

            OutlinedTextField(description, { description = it }, label = { Text(tr("البيان (اختياري)", "Description (optional)")) }, modifier = Modifier.fillMaxWidth(), minLines = 1)
            if (op in listOf("receipt", "payment", "bank")) PhotoField(photo, { photo = it }, if (op == "payment") tr("صورة الفاتورة", "Invoice photo") else tr("صورة", "Photo"))
            Spacer(Modifier.height(16.dp))
        }
    }

    if (confirm) {
        val rows = buildList {
            add(ConfirmRow(tr("العملية", "Operation"), opTitle(op)))
            add(ConfirmRow(tr("المبلغ", "Amount"), Fmt.money(amount, currency), emphasis = true, ltr = true))
            if (op == "exchange") add(ConfirmRow(tr("المستلم", "Received"), Fmt.money(toAmount, otherCur), ltr = true))
            if (op == "salary") add(ConfirmRow(tr("الخصم / الصافي", "Deduction / net"), "${Fmt.money(deduction, currency)} / ${Fmt.money(amount - deduction, currency)}"))
            when {
                customer != null -> add(ConfirmRow(tr("الزبون", "Customer"), customer.name))
                employee != null -> add(ConfirmRow(tr("الموظف", "Employee"), employee.name))
                payee.isNotBlank() -> add(ConfirmRow(tr("الطرف", "Party"), payee))
            }
            if (op == "payment" && categoryId != 0L) add(ConfirmRow(tr("الفئة", "Category"), s.category(categoryId)?.name ?: ""))
            if (op == "receipt" && customer != null && effectiveCredit != currency) add(ConfirmRow(tr("يُقيَّد على الحساب", "Credited"), Fmt.money(credited, effectiveCredit), ltr = true))
            if (usesBox && box != null) {
                add(ConfirmRow(tr("الصندوق", "Box"), box.displayName()))
                val curList = if (op == "exchange") listOf(currency, otherCur) else listOf(currency)
                curList.forEach { c ->
                    val delta = when {
                        op == "exchange" && c == otherCur -> toAmount
                        c == currency -> cashIn - cashOut
                        else -> 0L
                    }
                    add(ConfirmRow(tr("رصيد الصندوق بعد", "Box balance after") + " (${Fmt.curShort(c)})", Fmt.money(s.balance(box.id)[c] + delta, c), ltr = true))
                }
            }
            if (op in listOf("transfer", "topup")) s.box(toBoxId)?.let { tb ->
                add(ConfirmRow(tr("إلى", "To"), tb.displayName()))
                add(ConfirmRow(tr("رصيده بعد", "Its balance after"), Fmt.money(s.balance(tb.id)[currency] + amount, currency), ltr = true))
            }
            if (op in listOf("advance", "repay", "deduct", "salary") && employee != null) {
                val after = when (op) { "advance" -> advOwed + amount; "salary" -> advOwed - deduction; else -> advOwed - amount }
                add(ConfirmRow(tr("السلفة بعد", "Advance after"), Fmt.money(after, currency), ltr = true))
            }
            if (op == "due" && customer != null) add(ConfirmRow(tr("رصيد الزبون بعد", "Customer balance after"), Fmt.money(custBal[currency] + amount, currency), ltr = true))
        }
        ConfirmSheet(
            title = tr("راجع قبل الحفظ", "Review before saving"), rows = rows, busy = busy,
            onDismiss = { confirm = false },
            onConfirm = { if (overLimit) askManager = true else save(false) },
        )
    }
    if (askManager) ManagerPinDialog(s.settings.map["mgr_hash"], tr("سلفة فوق الحد المسموح", "Advance over the limit"),
        onOk = { askManager = false; save(true) }, onDismiss = { askManager = false })
}

@Composable
private fun BalanceCell(p: com.khazna.app.domain.Pair2) {
    Column(horizontalAlignment = Alignment.End) {
        if (p.usd != 0L || p.lbp == 0L) MoneyText(p.usd, Currency.USD)
        if (p.lbp != 0L) MoneyText(p.lbp, Currency.LBP)
        Text(when { p.usd > 0 || p.lbp > 0 -> tr("عليه", "owes"); p.usd < 0 || p.lbp < 0 -> tr("له (دفعة مقدمة)", "in credit"); else -> tr("لا شيء", "nothing") },
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun BoxChips(s: Snapshot, selected: Long, exclude: Long = -1, onlyPetty: Boolean = false, onSelect: (Long) -> Unit) {
    val list = s.activeBoxes.filter { it.id != exclude && (!onlyPetty || it.kind == BoxKind.PETTY) }
    ChoiceChips(list, list.firstOrNull { it.id == selected }, { b: BoxEntity -> b.displayName() + if (s.isOpen(b.id)) "" else Lang.t(" (مقفل)", " (closed)") }, { onSelect(it.id) })
}

/** Settle a work float: enter purchases (category, amount, photo); leftover returns to the box, or overspend is paid out. */
@Composable
fun SettleFloatScreen(floatId: Long) {
    val nav = LocalNav.current
    val vm = mainVM()
    val s = snapshotOrNull() ?: return
    val f = s.floats.firstOrNull { it.id == floatId } ?: return
    val busy by vm.busy.collectAsState()
    val requestKey = rememberSaveable { UUID.randomUUID().toString() }
    data class Line(val categoryId: Long, val amount: String, val description: String, val photo: String?)
    val lines = remember { mutableStateListOf(Line(0, "", "", null)) }
    var boxId by rememberSaveable { mutableLongStateOf(f.boxId) }
    var confirm by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val c = f.currency
    val outstanding = s.floatBal[f.id] ?: f.amount
    val spent = lines.sumOf { Money.parse(it.amount, c) ?: 0L }
    val returned = (outstanding - spent).coerceAtLeast(0)
    val extra = (spent - outstanding).coerceAtLeast(0)
    val age = (System.currentTimeMillis() - f.issuedAt) / 86_400_000L

    Scaffold(
        topBar = { KTopBar(tr("تسوية عهدة", "Settle float"), onBack = { nav.popBackStack() }) },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.padding(16.dp)) {
                    if (problem != null) Text(problem!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp))
                    PrimaryButton(tr("حفظ التسوية", "Save settlement"), {
                        problem = when {
                            lines.any { (Money.parse(it.amount, c) ?: 0L) <= 0 && it.amount.isNotBlank() } -> Lang.t("مبلغ غير صالح في أحد السطور.", "Invalid amount in a line.")
                            (returned > 0 || extra > 0) && !s.isOpen(boxId) -> Lang.t("الصندوق مقفل. افتحه أولاً.", "The box is closed. Open it first.")
                            extra > s.balance(boxId)[c] -> Lang.t("الرصيد غير كافٍ لدفع الفرق.", "Not enough cash to pay the difference.")
                            else -> null
                        }
                        if (problem == null) confirm = true
                    }, enabled = !busy)
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard {
                LabeledRow(tr("الموظف", "Employee")) { Text(s.employee(f.employeeId)?.name ?: "", style = MaterialTheme.typography.titleMedium) }
                LabeledRow(tr("مبلغ العهدة", "Float amount")) { MoneyText(f.amount, c) }
                LabeledRow(tr("عمرها", "Age")) { Text(Fmt.days(age)) }
            }
            Text(tr("المشتريات الفعلية", "Actual purchases"), style = MaterialTheme.typography.titleMedium)
            lines.forEachIndexed { i, l ->
                SectionCard(tr("سطر ${i + 1}", "Line ${i + 1}"), trailing = {
                    if (lines.size > 1) IconButton(onClick = { lines.removeAt(i) }) { Icon(Icons.Filled.Delete, tr("حذف السطر", "Remove line")) }
                }) {
                    ChoiceChips(s.categories.filter { it.active }, s.category(l.categoryId), { it.name }, { cat -> lines[i] = l.copy(categoryId = cat.id) })
                    Spacer(Modifier.height(8.dp))
                    AmountField(l.amount, { lines[i] = l.copy(amount = it) }, c, tr("المبلغ", "Amount"))
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(l.description, { lines[i] = l.copy(description = it) }, label = { Text(tr("البيان", "Description")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    PhotoField(l.photo, { lines[i] = l.copy(photo = it) }, tr("صورة الفاتورة", "Invoice photo"))
                }
            }
            OutlinedButton(onClick = { lines.add(Line(0, "", "", null)) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text(tr("إضافة مشترى", "Add purchase"))
            }
            SectionCard {
                LabeledRow(tr("مجموع المشتريات", "Total purchases")) { MoneyText(spent, c) }
                if (extra > 0) LabeledRow(tr("صرف إضافي للموظف من الصندوق", "Extra paid to employee from box")) { MoneyText(-extra, c, signed = true, colored = true) }
                else LabeledRow(tr("المتبقي يُعاد إلى الصندوق", "Leftover returned to box")) { MoneyText(returned, c, signed = true, colored = true) }
            }
            Text(tr("الصندوق", "Box"), style = MaterialTheme.typography.labelLarge)
            BoxChips(s, boxId) { boxId = it }
        }
    }
    if (confirm) ConfirmSheet(
        tr("تأكيد التسوية", "Confirm settlement"),
        listOf(
            ConfirmRow(tr("المشتريات (مصاريف)", "Purchases (expenses)"), Fmt.money(spent, c), true, ltr = true),
            if (extra > 0) ConfirmRow(tr("يُدفع للموظف", "Paid to employee"), Fmt.money(extra, c), ltr = true)
            else ConfirmRow(tr("يُعاد للصندوق", "Returned to box"), Fmt.money(returned, c), ltr = true),
            ConfirmRow(tr("الصندوق", "Box"), s.box(boxId)?.displayName() ?: ""),
            ConfirmRow(tr("رصيد العهدة بعد", "Float after"), Fmt.money(0, c), ltr = true),
        ),
        busy, onDismiss = { confirm = false },
        onConfirm = {
            val purchases = lines.mapNotNull { l -> Money.parse(l.amount, c)?.takeIf { it > 0 }?.let { Purchase(l.categoryId.takeIf { it != 0L }, it, l.description.ifBlank { null }, l.photo) } }
            vm.run({ v: VoucherEntity -> confirm = false; nav.popBackStack(); nav.navigate(R.voucher(v.id, true)) }) { settleFloat(requestKey, floatId, boxId, purchases) }
        },
    )
}
