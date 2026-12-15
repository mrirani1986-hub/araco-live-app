package com.khazna.app

import com.khazna.app.domain.Currency.LBP
import com.khazna.app.domain.Currency.USD
import com.khazna.app.domain.Ledger
import com.khazna.app.domain.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyTest {
    @Test fun conversionUsesIntegersAndRoundsHalfUp() {
        assertEquals(10_000L, Money.lbpToUsdCents(8_950_000, 89_500))
        assertEquals(8_950_000L, Money.usdCentsToLbp(10_000, 89_500))
        assertEquals(1L, Money.lbpToUsdCents(448, 89_500))   // 0.5005 cent → 1
        assertEquals(0L, Money.lbpToUsdCents(447, 89_500))   // 0.4994 cent → 0
        assertEquals(-1L, Money.lbpToUsdCents(-448, 89_500))
        assertEquals(895L, Money.usdCentsToLbp(1, 89_500))
        assertEquals(5L, Money.convert(5, USD, USD, 1))
    }

    @Test fun formatting() {
        assertEquals("1,234.56", Money.number(123_456, USD))
        assertEquals("8,950,000", Money.number(8_950_000, LBP))
        assertEquals("$1,000.00", Money.plain(Money.format(100_000, USD)))
        assertEquals("−$5.00", Money.plain(Money.format(-500, USD)))
        assertEquals("+8,950,000 ل.ل", Money.plain(Money.format(8_950_000, LBP, arabic = true, signed = true)))
        assertEquals("1,500", Money.number(150_000, USD, trimZeroCents = true))
        assertEquals("0.05", Money.number(5, USD))
    }

    @Test fun parsing() {
        assertEquals(123_450L, Money.parse("1,234.5", USD))
        assertEquals(100L, Money.parse("1", USD))
        assertEquals(8_950_000L, Money.parse("8,950,000", LBP))
        assertEquals(8_950_000L, Money.parse("٨٩٥٠٠٠٠", LBP))
        assertNull(Money.parse("1.5", LBP))
        assertNull(Money.parse("1.234", USD))
        assertNull(Money.parse("-5", USD))
        assertNull(Money.parse("abc", USD))
        assertNull(Money.parse("", USD))
    }

    @Test fun pettyTopUp() {
        assertEquals(12_500L, Ledger.topUpSuggestion(20_000, 7_500))
        assertEquals(0L, Ledger.topUpSuggestion(20_000, 25_000))
    }
}
