package com.khazna.app.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavHostController

val LocalNav = staticCompositionLocalOf<NavHostController> { error("no nav") }

/** Route builders, so screens never hand-write route strings. */
object R {
    const val HOME = "home"
    fun box(id: Long) = "box/$id"
    fun open(id: Long) = "count/open/$id"
    fun close(id: Long) = "count/close/$id"
    /** op = receipt|payment|advance|repay|deduct|salary|float|transfer|topup|exchange|bank|handover|due */
    fun op(op: String, box: Long = 0, person: Long = 0) = "op/$op?box=$box&person=$person"
    fun settle(floatId: Long) = "settle/$floatId"
    fun voucher(id: Long, fresh: Boolean = false) = "voucher/$id?fresh=$fresh"
    fun vouchers(filter: String = "") = "vouchers?f=$filter"
    const val CUSTOMERS = "customers"
    fun customer(id: Long) = "customer/$id"
    const val EMPLOYEES = "employees"
    fun employee(id: Long) = "employee/$id"
    const val FLOATS = "floats"
    const val REPORTS = "reports"
    fun report(kind: String, args: String = "") = "report/$kind?a=$args"
    const val SETTINGS = "settings"
    const val SET_CATEGORIES = "settings/categories"
    const val SET_BOXES = "settings/boxes"
    const val SET_SECURITY = "settings/security"
    const val SET_BACKUP = "settings/backup"
    const val SET_COMPANY = "settings/company"
    const val LOG = "log"
}
