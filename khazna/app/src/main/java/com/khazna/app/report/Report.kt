package com.khazna.app.report

import com.khazna.app.domain.Currency
import com.khazna.app.domain.Money
import com.khazna.app.ui.Fmt

/** A table cell: text, or an amount kept as Long minor units (exported to Excel as a real number). */
sealed class Cell {
    data class T(val text: String, val bold: Boolean = false) : Cell()
    data class N(val minor: Long, val currency: Currency, val signed: Boolean = false, val bold: Boolean = false) : Cell()
    data object E : Cell()

    fun display(): String = when (this) {
        is T -> text
        is N -> Fmt.money(minor, currency, signed)
        E -> ""
    }
}

data class Col(val title: String, val weight: Float = 1f, val numeric: Boolean = false)

data class Table(
    val title: String?,
    val cols: List<Col>,
    val rows: List<List<Cell>>,
    val total: List<Cell>? = null,
    /** optional navigation route per row (on-screen drill-down) */
    val links: List<String?> = emptyList(),
)

/** A line in the summary block. [check] marks the balancing equation line. */
data class SummaryLine(val label: String, val cells: List<Cell>, val bold: Boolean = false, val link: String? = null)

data class Report(
    val title: String,
    val filters: String,
    val summary: List<SummaryLine> = emptyList(),
    val tables: List<Table> = emptyList(),
    val notes: List<String> = emptyList(),
    val signatures: Boolean = false,
    /** null = nothing to check; true/false = the equation balances or not */
    val balanced: Boolean? = null,
)

fun t(s: String, bold: Boolean = false) = Cell.T(s, bold)
fun n(v: Long, c: Currency, signed: Boolean = false, bold: Boolean = false) = Cell.N(v, c, signed, bold)

/** Plain decimal text for Excel, exact (no floating point). */
fun Cell.N.excelValue(): String = when (currency.minorDigits) {
    0 -> minor.toString()
    else -> {
        val neg = minor < 0
        val a = Math.abs(minor)
        (if (neg) "-" else "") + (a / 100).toString() + "." + (a % 100).toString().padStart(2, '0')
    }
}

fun money(v: Long, c: Currency) = Money.format(v, c, com.khazna.app.ui.Lang.isAr)
