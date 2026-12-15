package com.khazna.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.khazna.app.domain.Currency
import kotlinx.coroutines.flow.Flow

data class BoxCurrencySum(val boxId: Long, val currency: Currency, val total: Long)
data class IdCurrencySum(val id: Long, val currency: Currency, val total: Long)

/**
 * Financial rows (vouchers, cash_movements, party_entries, expense_lines) are insert-only.
 * The single exception is [markVoided], which links an original voucher to its void.
 */
@Dao
interface LedgerDao {
    // ---------- boxes ----------
    @Insert suspend fun insertBox(box: BoxEntity): Long
    @Update suspend fun updateBox(box: BoxEntity)
    @Query("SELECT * FROM boxes ORDER BY sortOrder, id") fun boxesFlow(): Flow<List<BoxEntity>>
    @Query("SELECT * FROM boxes ORDER BY sortOrder, id") suspend fun boxes(): List<BoxEntity>
    @Query("SELECT * FROM boxes WHERE id = :id") suspend fun box(id: Long): BoxEntity?

    // ---------- balances (always computed from movements) ----------
    @Query("SELECT COALESCE(SUM(amount), 0) FROM cash_movements WHERE boxId = :boxId AND currency = :currency")
    suspend fun boxBalance(boxId: Long, currency: Currency): Long

    @Query("SELECT boxId, currency, SUM(amount) AS total FROM cash_movements GROUP BY boxId, currency")
    fun boxBalancesFlow(): Flow<List<BoxCurrencySum>>

    @Query("SELECT boxId, currency, SUM(amount) AS total FROM cash_movements GROUP BY boxId, currency")
    suspend fun boxBalances(): List<BoxCurrencySum>

    @Query("SELECT COUNT(*) FROM cash_movements WHERE boxId = :boxId")
    suspend fun movementCount(boxId: Long): Int

    // ---------- sessions ----------
    @Insert suspend fun insertSession(s: SessionEntity): Long
    @Update suspend fun updateSession(s: SessionEntity)
    @Query("SELECT * FROM sessions WHERE boxId = :boxId AND status = 'OPEN' LIMIT 1")
    suspend fun openSession(boxId: Long): SessionEntity?
    @Query("SELECT * FROM sessions WHERE id = :id") suspend fun session(id: Long): SessionEntity?
    @Query("SELECT * FROM sessions ORDER BY openedAt DESC") fun sessionsFlow(): Flow<List<SessionEntity>>
    @Query("SELECT * FROM sessions ORDER BY openedAt DESC") suspend fun sessions(): List<SessionEntity>
    @Query("SELECT * FROM sessions WHERE boxId = :boxId AND status = 'CLOSED' ORDER BY closedAt DESC LIMIT 1")
    suspend fun lastClosedSession(boxId: Long): SessionEntity?
    @Insert suspend fun insertCounts(c: List<SessionCountEntity>)
    @Query("SELECT * FROM session_counts WHERE sessionId = :sessionId ORDER BY phase, currency, denomination DESC")
    suspend fun counts(sessionId: Long): List<SessionCountEntity>

    // ---------- vouchers ----------
    @Insert suspend fun insertVoucher(v: VoucherEntity): Long
    @Query("SELECT * FROM vouchers WHERE id = :id") suspend fun voucher(id: Long): VoucherEntity?
    @Query("SELECT * FROM vouchers WHERE requestKey = :key") suspend fun voucherByKey(key: String): VoucherEntity?
    @Query("SELECT * FROM vouchers WHERE number = :number") suspend fun voucherByNumber(number: String): VoucherEntity?
    @Query("UPDATE vouchers SET status = 'VOIDED', voidedById = :voidId, voidReason = :reason WHERE id = :id AND status = 'ACTIVE'")
    suspend fun markVoided(id: Long, voidId: Long, reason: String): Int
    @Query("SELECT * FROM vouchers ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun recentVouchersFlow(limit: Int): Flow<List<VoucherEntity>>
    @Query("SELECT * FROM vouchers ORDER BY createdAt DESC, id DESC") fun vouchersFlow(): Flow<List<VoucherEntity>>
    @Query("SELECT * FROM vouchers ORDER BY createdAt, id") suspend fun vouchers(): List<VoucherEntity>
    @Query("SELECT * FROM vouchers WHERE id = :id") fun voucherFlow(id: Long): Flow<VoucherEntity?>
    @Query("SELECT COUNT(*) FROM vouchers") suspend fun voucherCount(): Int

    @Query("SELECT last FROM voucher_seq WHERE type = :type AND year = :year")
    suspend fun seqLast(type: VoucherType, year: Int): Int?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSeq(s: VoucherSeqEntity)

    // ---------- cash movements ----------
    @Insert suspend fun insertMovements(m: List<CashMovementEntity>)
    @Query("SELECT * FROM cash_movements WHERE voucherId = :voucherId ORDER BY id")
    suspend fun movementsOf(voucherId: Long): List<CashMovementEntity>
    @Query("SELECT * FROM cash_movements ORDER BY createdAt, id") suspend fun movements(): List<CashMovementEntity>
    @Query("SELECT * FROM cash_movements ORDER BY createdAt, id") fun movementsFlow(): Flow<List<CashMovementEntity>>

    // ---------- party entries ----------
    @Insert suspend fun insertParty(p: List<PartyEntryEntity>)
    @Query("SELECT * FROM party_entries WHERE voucherId = :voucherId ORDER BY id")
    suspend fun partyOf(voucherId: Long): List<PartyEntryEntity>
    @Query("SELECT * FROM party_entries ORDER BY createdAt, id") suspend fun partyEntries(): List<PartyEntryEntity>
    @Query("SELECT * FROM party_entries ORDER BY createdAt, id") fun partyEntriesFlow(): Flow<List<PartyEntryEntity>>

    @Query("SELECT COALESCE(SUM(amount), 0) FROM party_entries WHERE partyType = 'CUSTOMER' AND customerId = :id AND currency = :currency")
    suspend fun customerBalance(id: Long, currency: Currency): Long
    @Query("SELECT COALESCE(SUM(amount), 0) FROM party_entries WHERE partyType = 'ADVANCE' AND employeeId = :id AND currency = :currency")
    suspend fun advanceBalance(id: Long, currency: Currency): Long
    @Query("SELECT COALESCE(SUM(amount), 0) FROM party_entries WHERE partyType = 'FLOAT' AND floatId = :floatId")
    suspend fun floatBalance(floatId: Long): Long

    @Query("SELECT customerId AS id, currency, SUM(amount) AS total FROM party_entries WHERE partyType = 'CUSTOMER' GROUP BY customerId, currency")
    fun customerBalancesFlow(): Flow<List<IdCurrencySum>>
    @Query("SELECT employeeId AS id, currency, SUM(amount) AS total FROM party_entries WHERE partyType = 'ADVANCE' GROUP BY employeeId, currency")
    fun advanceBalancesFlow(): Flow<List<IdCurrencySum>>
    @Query("SELECT floatId AS id, currency, SUM(amount) AS total FROM party_entries WHERE partyType = 'FLOAT' GROUP BY floatId, currency")
    fun floatBalancesFlow(): Flow<List<IdCurrencySum>>

    // ---------- expenses ----------
    @Insert suspend fun insertExpenses(e: List<ExpenseLineEntity>)
    @Query("SELECT * FROM expense_lines WHERE voucherId = :voucherId ORDER BY id")
    suspend fun expensesOf(voucherId: Long): List<ExpenseLineEntity>
    @Query("SELECT * FROM expense_lines ORDER BY createdAt, id") suspend fun expenses(): List<ExpenseLineEntity>
    @Query("SELECT * FROM expense_lines ORDER BY createdAt, id") fun expensesFlow(): Flow<List<ExpenseLineEntity>>
    @Query("SELECT * FROM vouchers ORDER BY createdAt, id") fun allVouchersFlow(): Flow<List<VoucherEntity>>

    // ---------- floats ----------
    @Insert suspend fun insertFloat(f: FloatEntity): Long
    @Update suspend fun updateFloat(f: FloatEntity)
    @Query("SELECT * FROM floats WHERE id = :id") suspend fun floatById(id: Long): FloatEntity?
    @Query("SELECT * FROM floats ORDER BY issuedAt DESC") fun floatsFlow(): Flow<List<FloatEntity>>
    @Query("SELECT * FROM floats ORDER BY issuedAt DESC") suspend fun floats(): List<FloatEntity>

    // ---------- people & categories ----------
    @Insert suspend fun insertCustomer(c: CustomerEntity): Long
    @Update suspend fun updateCustomer(c: CustomerEntity)
    @Query("SELECT * FROM customers ORDER BY name") fun customersFlow(): Flow<List<CustomerEntity>>
    @Query("SELECT * FROM customers ORDER BY name") suspend fun customers(): List<CustomerEntity>
    @Query("SELECT * FROM customers WHERE id = :id") suspend fun customer(id: Long): CustomerEntity?

    @Insert suspend fun insertEmployee(e: EmployeeEntity): Long
    @Update suspend fun updateEmployee(e: EmployeeEntity)
    @Query("SELECT * FROM employees ORDER BY name") fun employeesFlow(): Flow<List<EmployeeEntity>>
    @Query("SELECT * FROM employees ORDER BY name") suspend fun employees(): List<EmployeeEntity>
    @Query("SELECT * FROM employees WHERE id = :id") suspend fun employee(id: Long): EmployeeEntity?

    @Insert suspend fun insertCategory(c: CategoryEntity): Long
    @Update suspend fun updateCategory(c: CategoryEntity)
    @Query("SELECT * FROM categories ORDER BY sortOrder, id") fun categoriesFlow(): Flow<List<CategoryEntity>>
    @Query("SELECT * FROM categories ORDER BY sortOrder, id") suspend fun categories(): List<CategoryEntity>

    // ---------- settings ----------
    @Query("SELECT * FROM settings") suspend fun settings(): List<SettingEntity>
    @Query("SELECT * FROM settings") fun settingsFlow(): Flow<List<SettingEntity>>
    @Query("SELECT value FROM settings WHERE `key` = :key") suspend fun setting(key: String): String?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSetting(s: SettingEntity)

    // ---------- activity log (insert-only) ----------
    @Insert suspend fun insertLog(l: ActivityLogEntity): Long
    @Query("SELECT * FROM activity_log ORDER BY at DESC, id DESC") fun logFlow(): Flow<List<ActivityLogEntity>>
    @Query("SELECT * FROM activity_log ORDER BY at, id") suspend fun log(): List<ActivityLogEntity>
}
