package com.masrofi.app.data

import android.content.Context
import com.masrofi.app.R
import com.masrofi.app.domain.CycleRange
import com.masrofi.app.domain.Snapshot
import com.masrofi.app.ui.components.categoryName
import com.masrofi.app.util.Files
import com.masrofi.app.util.Fmt
import com.masrofi.app.util.LocaleHelper
import java.io.File
import java.time.LocalDate

object CsvExporter {
    private fun esc(v: String): String =
        if (v.contains(',') || v.contains('"') || v.contains('\n')) "\"" + v.replace("\"", "\"\"") + "\"" else v

    private fun plain(amount: Double, currency: String) = Fmt.number(amount, currency).replace(",", "")

    /** Writes a UTF-8 CSV with BOM so Excel shows Arabic correctly. [range] null = all data. */
    fun export(appCtx: Context, snap: Snapshot, range: CycleRange?): File {
        val ctx = LocaleHelper.wrap(appCtx) // use the in-app language, not the system one
        val s = snap.settings
        val sb = StringBuilder()
        sb.append('﻿')
        sb.append(
            listOf(
                R.string.csv_date, R.string.csv_type, R.string.csv_category, R.string.csv_amount, R.string.csv_currency,
                R.string.csv_amount_usd, R.string.csv_amount_lbp, R.string.csv_note, R.string.csv_cycle,
            ).joinToString(",") { esc(ctx.getString(it)) }
        ).append("\r\n")

        data class Row(val day: Long, val created: Long, val cols: List<String>)
        val rows = mutableListOf<Row>()
        fun cycleLabel(day: Long): String {
            val r = snap.ranges.firstOrNull { it.contains(day) } ?: return ""
            return LocalDate.ofEpochDay(r.cycle.startDay).toString()
        }
        val exps = if (range == null) snap.expenses else snap.expensesIn(range)
        val incs = if (range == null) snap.incomes else snap.incomesIn(range)
        exps.forEach { e ->
            val cat = snap.category(e.categoryId)
            rows += Row(e.day, e.createdAt, listOf(
                LocalDate.ofEpochDay(e.day).toString(), ctx.getString(R.string.csv_expense),
                cat?.let { categoryName(ctx, it) } ?: "", plain(e.amount, e.currency), e.currency,
                plain(s.convert(e.amount, e.currency, Currency.USD), Currency.USD),
                plain(s.convert(e.amount, e.currency, Currency.LBP), Currency.LBP), e.note, cycleLabel(e.day),
            ))
        }
        incs.forEach { i ->
            val type = when (i.type) {
                IncomeType.SALARY -> R.string.income_salary
                IncomeType.CARRY -> R.string.income_carry
                else -> R.string.income_extra
            }
            rows += Row(i.day, i.createdAt, listOf(
                LocalDate.ofEpochDay(i.day).toString(), ctx.getString(type), "", plain(i.amount, i.currency), i.currency,
                plain(s.convert(i.amount, i.currency, Currency.USD), Currency.USD),
                plain(s.convert(i.amount, i.currency, Currency.LBP), Currency.LBP), i.note, cycleLabel(i.day),
            ))
        }
        val deps = if (range == null) snap.deposits else snap.depositsIn(range)
        val goalById = snap.goals.associateBy { it.id }
        deps.forEach { d ->
            rows += Row(d.day, d.createdAt, listOf(
                LocalDate.ofEpochDay(d.day).toString(),
                ctx.getString(if (d.amount >= 0) R.string.csv_saving else R.string.csv_saving_withdraw),
                goalById[d.goalId]?.name ?: "", plain(d.amount, d.currency), d.currency,
                plain(s.convert(d.amount, d.currency, Currency.USD), Currency.USD),
                plain(s.convert(d.amount, d.currency, Currency.LBP), Currency.LBP), "", cycleLabel(d.day),
            ))
        }
        rows.sortedWith(compareBy<Row> { it.day }.thenBy { it.created }).forEach { r ->
            sb.append(r.cols.joinToString(",") { esc(it) }).append("\r\n")
        }
        val name = if (range == null) "masrofi_all_${LocalDate.now()}.csv"
        else "masrofi_cycle_${LocalDate.ofEpochDay(range.cycle.startDay)}.csv"
        val file = File(Files.exportsDir(ctx), name)
        file.writeText(sb.toString(), Charsets.UTF_8)
        return file
    }
}
