package com.khazna.app

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.khazna.app.data.KhaznaDatabase
import com.khazna.app.domain.CashService
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors

/** In-memory database + a controllable clock that moves one minute per read. */
class TestEnv(start: LocalDateTime = LocalDateTime.of(2026, 6, 1, 8, 0)) {
    val zone: ZoneId = ZoneId.of("Asia/Beirut")
    var now: Long = start.atZone(zone).toInstant().toEpochMilli()
    val db: KhaznaDatabase = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KhaznaDatabase::class.java)
        .setQueryExecutor(Executors.newSingleThreadExecutor())
        .setTransactionExecutor(Executors.newSingleThreadExecutor())
        .build()
    val dao get() = db.dao()
    val svc = CashService(db, { now.also { now += 60_000 } }, zone)

    fun close() = db.close()
}

const val USD100 = 10_000L // $100 in cents
fun usd(dollars: Long) = dollars * 100
