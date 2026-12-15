package com.khazna.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.khazna.app.domain.Currency

enum class BoxKind { MAIN, PETTY, OTHER }
enum class SessionStatus { OPEN, CLOSED }
enum class CountPhase { OPEN, CLOSE }
enum class VoucherStatus { ACTIVE, VOIDED }
enum class PartyType { CUSTOMER, ADVANCE, FLOAT }
enum class ExpenseSource { DIRECT, FLOAT, SALARY }
enum class FloatStatus { OPEN, SETTLED, VOIDED }

/** Voucher types; [prefix] is used in the printed number, e.g. REC-2026-0001. */
enum class VoucherType(val prefix: String) {
    OPENING("OPN"),
    RECEIPT("REC"),
    PAYMENT("PAY"),
    ADVANCE("ADV"),
    ADVANCE_REPAY("ARP"),
    ADVANCE_DEDUCT("DED"),
    SALARY("SAL"),
    FLOAT_ISSUE("FLT"),
    FLOAT_SETTLE("FLS"),
    TRANSFER("TRF"),
    EXCHANGE("EXC"),
    BANK_DEPOSIT("BNK"),
    HANDOVER("HND"),
    CUSTOMER_DUE("INV"),
    ADJUSTMENT("ADJ"),
    VOID("VOD"),
}

/** What a cash movement means; drives the "where did the money go" report. */
enum class MoveKind {
    OPENING, CUSTOMER_IN, OTHER_IN, EXPENSE_OUT, ADVANCE_OUT, ADVANCE_REPAY_IN, SALARY_OUT,
    FLOAT_OUT, FLOAT_RETURN_IN, FLOAT_EXTRA_OUT, TRANSFER_IN, TRANSFER_OUT, EXCHANGE_IN,
    EXCHANGE_OUT, BANK_OUT, HANDOVER_OUT, DIFF
}

/** What a party entry means. Positive amounts mean the party owes us more. */
enum class PartyKind {
    OPENING, DUE, PAYMENT, ADVANCE_GIVEN, ADVANCE_REPAID, ADVANCE_DEDUCTED,
    FLOAT_GIVEN, FLOAT_PURCHASES, FLOAT_RETURNED, FLOAT_EXTRA_PAID
}

@Entity(tableName = "boxes")
data class BoxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: BoxKind,
    val pettyTargetUsd: Long = 0,
    val pettyTargetLbp: Long = 0,
    val active: Boolean = true,
    val sortOrder: Int = 0,
    val createdAt: Long,
)

@Entity(tableName = "sessions", indices = [Index("boxId", "status")])
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val boxId: Long,
    val status: SessionStatus,
    val openedAt: Long,
    val openExpectedUsd: Long,
    val openExpectedLbp: Long,
    val openCountedUsd: Long,
    val openCountedLbp: Long,
    val openNote: String? = null,
    val closedAt: Long? = null,
    val closeExpectedUsd: Long? = null,
    val closeExpectedLbp: Long? = null,
    val closeCountedUsd: Long? = null,
    val closeCountedLbp: Long? = null,
    val closeNote: String? = null,
    val reopenCount: Int = 0,
)

@Entity(tableName = "session_counts", indices = [Index("sessionId")])
data class SessionCountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val phase: CountPhase,
    val currency: Currency,
    /** face value in minor units (USD 100 → 10000 cents) */
    val denomination: Long,
    val quantity: Long,
)

@Entity(
    tableName = "vouchers",
    indices = [Index(value = ["number"], unique = true), Index(value = ["requestKey"], unique = true),
        Index("type"), Index("createdAt"), Index("customerId"), Index("employeeId")]
)
data class VoucherEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val number: String,
    val type: VoucherType,
    val year: Int,
    val seq: Int,
    val createdAt: Long,
    val boxId: Long? = null,
    val toBoxId: Long? = null,
    val sessionId: Long? = null,
    val customerId: Long? = null,
    val employeeId: Long? = null,
    val floatId: Long? = null,
    val payee: String? = null,
    val categoryId: Long? = null,
    val description: String? = null,
    val amount: Long,
    val currency: Currency,
    /** second amount: exchange "to", amount credited to a customer, salary deduction... */
    val amount2: Long? = null,
    val currency2: Currency? = null,
    /** LBP per 1 USD in force when this voucher was saved */
    val rate: Long,
    val status: VoucherStatus = VoucherStatus.ACTIVE,
    val voidOfId: Long? = null,
    val voidedById: Long? = null,
    val voidReason: String? = null,
    val photoPath: String? = null,
    val invoiceRef: String? = null,
    val requestKey: String,
)

@Entity(tableName = "voucher_seq", primaryKeys = ["type", "year"])
data class VoucherSeqEntity(val type: VoucherType, val year: Int, val last: Int)

@Entity(
    tableName = "cash_movements",
    indices = [Index("boxId", "currency"), Index("voucherId"), Index("createdAt")]
)
data class CashMovementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val voucherId: Long,
    val boxId: Long,
    val sessionId: Long?,
    val currency: Currency,
    /** signed: positive = money in, negative = money out */
    val amount: Long,
    val kind: MoveKind,
    val rate: Long,
    val createdAt: Long,
)

@Entity(
    tableName = "party_entries",
    indices = [Index("partyType", "customerId"), Index("partyType", "employeeId"), Index("voucherId"), Index("floatId")]
)
data class PartyEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val voucherId: Long,
    val partyType: PartyType,
    val customerId: Long? = null,
    val employeeId: Long? = null,
    val floatId: Long? = null,
    val currency: Currency,
    /** signed: positive = the party owes us more */
    val amount: Long,
    val kind: PartyKind,
    val rate: Long,
    val createdAt: Long,
)

@Entity(tableName = "expense_lines", indices = [Index("voucherId"), Index("categoryId"), Index("createdAt")])
data class ExpenseLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val voucherId: Long,
    val categoryId: Long?,
    val currency: Currency,
    val amount: Long,
    val source: ExpenseSource,
    val boxId: Long? = null,
    val employeeId: Long? = null,
    val description: String? = null,
    val photoPath: String? = null,
    val createdAt: Long,
)

@Entity(tableName = "floats", indices = [Index("employeeId"), Index("status")])
data class FloatEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val employeeId: Long,
    val boxId: Long,
    val currency: Currency,
    val amount: Long,
    val issueVoucherId: Long? = null,
    val issuedAt: Long,
    val settledAt: Long? = null,
    val settleVoucherId: Long? = null,
    val status: FloatStatus = FloatStatus.OPEN,
    val description: String? = null,
)

@Entity(tableName = "customers")
data class CustomerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val phone: String? = null,
    val createdAt: Long,
    val active: Boolean = true,
)

@Entity(tableName = "employees")
data class EmployeeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val phone: String? = null,
    /** 0 = no limit */
    val advanceLimitUsd: Long = 0,
    val advanceLimitLbp: Long = 0,
    val createdAt: Long,
    val active: Boolean = true,
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val active: Boolean = true,
    val sortOrder: Int = 0,
)

@Entity(tableName = "settings")
data class SettingEntity(@PrimaryKey val key: String, val value: String)

@Entity(tableName = "activity_log", indices = [Index("at")])
data class ActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val action: String,
    val entity: String,
    val entityId: Long? = null,
    val details: String,
)
