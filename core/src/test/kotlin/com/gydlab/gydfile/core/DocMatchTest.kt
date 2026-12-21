package com.gydlab.gydfile.core

import com.gydlab.gydfile.core.gyd.DocMatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocMatchTest {
    private val t0 = 1_797_800_000_000L
    private val hour = 3_600_000L
    private val order = DocMatch.Candidate("A", "PURCHASE", "Order 408-1234567-1234567", t0, listOf("408-1234567-1234567"), listOf("54999.00"))
    private val flight = DocMatch.Candidate("B", "TRAVEL", "Travel: PNR K7XQ2M", t0 - 30 * hour, listOf("K7XQ2M"), emptyList())
    private val swiggy = DocMatch.Candidate("C", "PAYMENT", "Paid ₹1,499 to Swiggy", t0, listOf("612300004444"), listOf("1499.00"))

    @Test fun invoiceFindsItsOrder() {
        val doc = DocMatch.Doc("Invoice_408-1234567-1234567.pdf", t0 + hour, "Tax Invoice Order Number: 408-1234567-1234567 Total ₹54,999.00 1 Year Manufacturer Warranty")
        val m = DocMatch.best(doc, listOf(order, flight, swiggy))!!
        assertEquals("A", m.itemId)
        assertTrue("same reference (408-1234567-1234567)" in m.reasons)
        assertTrue(m.folder.startsWith("Gyd/Purchases/"))
        assertEquals(12, DocMatch.warrantyMonths(doc.text))
    }

    @Test fun eTicketFindsItsBookingDaysLater() {
        val doc = DocMatch.Doc("eticket.pdf", t0 + 48 * hour, "IndiGo E-Ticket PNR: K7XQ2M Flight 6E 2134")
        assertEquals("B", DocMatch.best(doc, listOf(order, flight, swiggy))?.itemId)
    }

    @Test fun paymentScreenshotByAmountKindAndTime() {
        val doc = DocMatch.Doc("Screenshot_20261221-0911.png", t0 + 10 * 60_000, "Payment successful ₹1,499 to Swiggy")
        assertEquals("C", DocMatch.best(doc, listOf(order, flight, swiggy))?.itemId)
    }

    @Test fun unrelatedFilesStayPut() {
        assertNull(DocMatch.best(DocMatch.Doc("holiday.jpg", t0, ""), listOf(order, flight, swiggy)))
        // Same day and an amount-like number, but nothing that reads like this purchase.
        assertNull(DocMatch.best(DocMatch.Doc("notes.pdf", t0 + hour, "Meeting notes, 54999 steps"), listOf(order)))
    }

    @Test fun warrantyWordings() {
        assertEquals(24, DocMatch.warrantyMonths("Warranty: 24 months from invoice date"))
        assertEquals(6, DocMatch.warrantyMonths("6 months warranty on accessories"))
        assertEquals(36, DocMatch.warrantyMonths("Comes with 3 years of manufacturer warranty"))
        assertNull(DocMatch.warrantyMonths("No warranty for opened items"))
        assertTrue(DocMatch.amountIn("1499.00", "Total Rs. 1,499.00"))
        assertTrue(!DocMatch.amountIn("1499.00", "Total Rs. 11,499.00"))
    }
}
