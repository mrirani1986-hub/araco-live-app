package com.masrofi.app.data

import android.content.Context
import android.net.Uri
import com.masrofi.app.util.Files
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Full backup to one .zip file: data.json + every receipt photo. */
object BackupManager {
    private const val DATA = "masrofi.json"
    private const val RECEIPTS = "receipts/"

    suspend fun backup(ctx: Context, repo: Repository, out: Uri) {
        val d = repo.dump()
        val s = repo.settings.current
        val json = JSONObject().apply {
            put("app", "masrofi")
            put("version", 1)
            put("settings", JSONObject().apply {
                put("language", s.language); put("mainCurrency", s.mainCurrency); put("rate", s.rate)
                put("salaryAmount", s.salaryAmount); put("salaryCurrency", s.salaryCurrency); put("payday", s.payday)
                put("notificationsEnabled", s.notificationsEnabled); put("notifyOnDueDay", s.notifyOnDueDay)
                put("notifyDaysBefore", s.notifyDaysBefore); put("notifyHour", s.notifyHour)
                put("lastCategoryId", s.lastCategoryId); put("lastCurrency", s.lastCurrency)
            })
            put("categories", JSONArray(d.categories.map {
                JSONObject().put("id", it.id).put("key", it.key ?: JSONObject.NULL).put("name", it.name ?: JSONObject.NULL)
                    .put("emoji", it.emoji).put("color", it.color).put("sortOrder", it.sortOrder)
                    .put("budget", it.budget ?: JSONObject.NULL).put("budgetCurrency", it.budgetCurrency ?: JSONObject.NULL)
            }))
            put("cycles", JSONArray(d.cycles.map {
                JSONObject().put("id", it.id).put("startDay", it.startDay).put("plannedEndDay", it.plannedEndDay)
            }))
            put("incomes", JSONArray(d.incomes.map {
                JSONObject().put("id", it.id).put("amount", it.amount).put("currency", it.currency).put("type", it.type)
                    .put("note", it.note).put("day", it.day).put("createdAt", it.createdAt)
                    .put("recurringId", it.recurringId ?: JSONObject.NULL)
            }))
            put("recurringIncomes", JSONArray(d.recurringIncomes.map {
                JSONObject().put("id", it.id).put("name", it.name).put("amount", it.amount).put("currency", it.currency)
                    .put("dayOfMonth", it.dayOfMonth).put("autoAdd", it.autoAdd).put("active", it.active)
                    .put("lastCycleId", it.lastCycleId ?: JSONObject.NULL)
            }))
            put("goals", JSONArray(d.goals.map {
                JSONObject().put("id", it.id).put("name", it.name).put("emoji", it.emoji).put("target", it.target)
                    .put("currency", it.currency).put("deadline", it.deadline ?: JSONObject.NULL).put("createdAt", it.createdAt)
            }))
            put("debts", JSONArray(d.debts.map {
                JSONObject().put("id", it.id).put("person", it.person).put("direction", it.direction).put("amount", it.amount)
                    .put("currency", it.currency).put("startDay", it.startDay).put("dueDate", it.dueDate ?: JSONObject.NULL)
                    .put("installment", it.installment ?: JSONObject.NULL).put("installmentDay", it.installmentDay ?: JSONObject.NULL)
                    .put("reminders", it.reminders).put("note", it.note).put("createdAt", it.createdAt)
            }))
            put("debtPayments", JSONArray(d.debtPayments.map {
                JSONObject().put("id", it.id).put("debtId", it.debtId).put("amount", it.amount).put("currency", it.currency)
                    .put("day", it.day).put("expenseId", it.expenseId ?: JSONObject.NULL).put("incomeId", it.incomeId ?: JSONObject.NULL)
                    .put("createdAt", it.createdAt)
            }))
            put("deposits", JSONArray(d.deposits.map {
                JSONObject().put("id", it.id).put("goalId", it.goalId).put("amount", it.amount).put("currency", it.currency)
                    .put("day", it.day).put("createdAt", it.createdAt)
            }))
            put("expenses", JSONArray(d.expenses.map {
                JSONObject().put("id", it.id).put("amount", it.amount).put("currency", it.currency).put("categoryId", it.categoryId)
                    .put("note", it.note).put("day", it.day).put("receiptPath", it.receiptPath ?: JSONObject.NULL)
                    .put("billId", it.billId ?: JSONObject.NULL).put("createdAt", it.createdAt)
            }))
            put("bills", JSONArray(d.bills.map {
                JSONObject().put("id", it.id).put("name", it.name).put("amount", it.amount).put("currency", it.currency)
                    .put("categoryId", it.categoryId).put("dueDay", it.dueDay).put("active", it.active).put("dueDate", it.dueDate ?: JSONObject.NULL)
            }))
            put("payments", JSONArray(d.payments.map {
                JSONObject().put("id", it.id).put("billId", it.billId).put("cycleId", it.cycleId).put("expenseId", it.expenseId)
            }))
        }
        ctx.contentResolver.openOutputStream(out, "w")?.use { os ->
            ZipOutputStream(os.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(DATA))
                zip.write(json.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                val used = d.expenses.mapNotNull { it.receiptPath }.toSet()
                Files.receiptsDir(ctx).listFiles()?.filter { it.name in used }?.forEach { f ->
                    zip.putNextEntry(ZipEntry(RECEIPTS + f.name))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        } ?: error("Cannot open output")
    }

    private fun JSONObject.optStr(k: String): String? = if (isNull(k)) null else optString(k)
    private fun JSONObject.optLongOrNull(k: String): Long? = if (!has(k) || isNull(k)) null else getLong(k)

    private fun <T> JSONArray.map(f: (JSONObject) -> T): List<T> = (0 until length()).map { f(getJSONObject(it)) }
    /** Arrays added in later versions are missing from older backups. */
    private fun <T> JSONObject.list(k: String, f: (JSONObject) -> T): List<T> = optJSONArray(k)?.map(f) ?: emptyList()

    /** Restores the backup, replacing all current data. Throws on an invalid file. */
    suspend fun restore(ctx: Context, repo: Repository, src: Uri) {
        val tmpDir = File(ctx.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        var jsonText: String? = null
        ctx.contentResolver.openInputStream(src)?.use { ins ->
            ZipInputStream(ins.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    when {
                        e.name == DATA -> jsonText = zip.readBytes().toString(Charsets.UTF_8)
                        e.name.startsWith(RECEIPTS) && !e.isDirectory -> {
                            val name = File(e.name).name
                            if (name.isNotBlank() && !name.contains("..")) {
                                File(tmpDir, name).outputStream().use { zip.copyTo(it) }
                            }
                        }
                    }
                }
            }
        } ?: error("Cannot open input")
        val root = JSONObject(jsonText ?: error("Not a Masrofi backup"))
        require(root.optString("app") == "masrofi") { "Not a Masrofi backup" }

        val data = BackupData(
            categories = root.getJSONArray("categories").map {
                Category(it.getLong("id"), it.optStr("key"), it.optStr("name"), it.getString("emoji"), it.getLong("color"), it.getInt("sortOrder"),
                    if (it.isNull("budget") || !it.has("budget")) null else it.getDouble("budget"), it.optStr("budgetCurrency"))
            },
            cycles = root.getJSONArray("cycles").map { Cycle(it.getLong("id"), it.getLong("startDay"), it.getLong("plannedEndDay")) },
            incomes = root.getJSONArray("incomes").map {
                Income(it.getLong("id"), it.getDouble("amount"), it.getString("currency"), it.getString("type"), it.optString("note"), it.getLong("day"), it.getLong("createdAt"), it.optLongOrNull("recurringId"))
            },
            expenses = root.getJSONArray("expenses").map {
                Expense(it.getLong("id"), it.getDouble("amount"), it.getString("currency"), it.getLong("categoryId"), it.optString("note"),
                    it.getLong("day"), it.optStr("receiptPath"), it.optLongOrNull("billId"), it.getLong("createdAt"))
            },
            bills = root.getJSONArray("bills").map {
                Bill(it.getLong("id"), it.getString("name"), it.getDouble("amount"), it.getString("currency"), it.getLong("categoryId"), it.getInt("dueDay"), it.getBoolean("active"), it.optLongOrNull("dueDate"))
            },
            payments = root.getJSONArray("payments").map {
                BillPayment(it.getLong("id"), it.getLong("billId"), it.getLong("cycleId"), it.getLong("expenseId"))
            },
            recurringIncomes = root.list("recurringIncomes") {
                RecurringIncome(it.getLong("id"), it.getString("name"), it.getDouble("amount"), it.getString("currency"), it.getInt("dayOfMonth"),
                    it.optBoolean("autoAdd", true), it.optBoolean("active", true), it.optLongOrNull("lastCycleId"))
            },
            goals = root.list("goals") {
                SavingsGoal(it.getLong("id"), it.getString("name"), it.optString("emoji", "🎯"), it.getDouble("target"), it.getString("currency"),
                    it.optLongOrNull("deadline"), it.getLong("createdAt"))
            },
            debts = root.list("debts") {
                Debt(it.getLong("id"), it.getString("person"), it.getString("direction"), it.getDouble("amount"), it.getString("currency"),
                    it.getLong("startDay"), it.optLongOrNull("dueDate"),
                    if (it.has("installment") && !it.isNull("installment")) it.getDouble("installment") else null,
                    if (it.has("installmentDay") && !it.isNull("installmentDay")) it.getInt("installmentDay") else null,
                    it.optBoolean("reminders", true), it.optString("note"), it.getLong("createdAt"))
            },
            debtPayments = root.list("debtPayments") {
                DebtPayment(it.getLong("id"), it.getLong("debtId"), it.getDouble("amount"), it.getString("currency"), it.getLong("day"),
                    it.optLongOrNull("expenseId"), it.optLongOrNull("incomeId"), it.getLong("createdAt"))
            },
            deposits = root.list("deposits") {
                SavingsDeposit(it.getLong("id"), it.getLong("goalId"), it.getDouble("amount"), it.getString("currency"), it.getLong("day"), it.getLong("createdAt"))
            },
        )
        repo.replaceAll(data)

        val receipts = Files.receiptsDir(ctx)
        receipts.listFiles()?.forEach { it.delete() }
        tmpDir.listFiles()?.forEach { it.copyTo(File(receipts, it.name), overwrite = true) }
        tmpDir.deleteRecursively()

        val js = root.getJSONObject("settings")
        repo.settings.update {
            it.copy(
                onboarded = true,
                language = js.optString("language", it.language),
                mainCurrency = js.optString("mainCurrency", it.mainCurrency),
                rate = js.optDouble("rate", it.rate),
                salaryAmount = js.optDouble("salaryAmount", it.salaryAmount),
                salaryCurrency = js.optString("salaryCurrency", it.salaryCurrency),
                payday = js.optInt("payday", it.payday),
                notificationsEnabled = js.optBoolean("notificationsEnabled", it.notificationsEnabled),
                notifyOnDueDay = js.optBoolean("notifyOnDueDay", it.notifyOnDueDay),
                notifyDaysBefore = js.optInt("notifyDaysBefore", it.notifyDaysBefore),
                notifyHour = js.optInt("notifyHour", it.notifyHour),
                lastCategoryId = js.optLong("lastCategoryId", it.lastCategoryId),
                lastCurrency = js.optString("lastCurrency", it.lastCurrency),
            )
        }
    }
}
