package com.gydlab.gydfile.core

import com.gydlab.gydfile.core.text.PlainText
import com.gydlab.gydfile.core.text.TextFind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TextFindTest {
    @Test fun ignoresCapitals() = assertEquals(listOf(0..6, 12..18), TextFind.matches("Invoice and INVOICE", "invoice"))

    @Test fun findsWordsSplitOverLines() = assertEquals(listOf(4..14), TextFind.matches("The total \n due is 5", "total due"))

    @Test fun symbolsAreJustText() {
        assertEquals(listOf(1..5), TextFind.matches("(1.50)", "1.50)"))
        assertEquals(emptyList(), TextFind.matches("1x50", "1.50"))
    }

    @Test fun blankFindsNothing() = assertEquals(emptyList(), TextFind.matches("some text", "  "))

    @Test fun hindiText() = assertEquals(1, TextFind.matches("कुल राशि ₹500", "राशि").size)

    @Test fun stopsAtTheLimit() = assertEquals(3, TextFind.matches("a a a a a", "a", 3).size)

    @Test fun startsFromWhereYouAre() {
        val m = TextFind.matches("x..x..x", "x")
        assertEquals(1, TextFind.firstFrom(m, 2))
        assertEquals(0, TextFind.firstFrom(m, 99))
        assertEquals(-1, TextFind.firstFrom(emptyList(), 0))
    }

    @Test fun nextAndPreviousGoRound() {
        assertEquals(0, TextFind.step(2, 3, true))
        assertEquals(2, TextFind.step(0, 3, false))
        assertEquals(-1, TextFind.step(0, 0, true))
    }

    @Test fun onlyPlainTextCanBeEdited() {
        assertEquals("₹ ok\r\n", PlainText.decode("₹ ok\r\n".toByteArray()))
        assertNull(PlainText.decode(byteArrayOf(0x41, 0xE9.toByte(), 0x42)))
        assertNull(PlainText.decode(byteArrayOf(0x41, 0, 0x42)))
    }
}
