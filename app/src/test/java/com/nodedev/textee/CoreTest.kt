package com.nodedev.textee

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

class CoreTest {
    @Test fun codes() {
        assertEquals("482913", Classify.code("482 913 is your one-time code"))
        assertEquals("770154", Classify.code("Your OTP is 770154. Do not share. Valid for 5 minutes."))
        assertEquals("123456", Classify.code("G-123456 is your Google verification code."))
        assertEquals("9921", Classify.code("Use PIN 9921 to pay PHP 1500.00"))
        assertEquals("445566", Classify.code("OTP 445566 for your P2500 payment"))
        assertNull(Classify.code("Meet me at 5, bring 1500"))
        assertNull(Classify.code("Your code is ready, call 09171234567"))
    }

    @Test fun tabs() {
        assertEquals(Tab.PERSONAL, Classify.tab("+639171234567", "Are we still on for Saturday?", false))
        assertEquals(Tab.PERSONAL, Classify.tab("+639171234567", "Claim now http://x.top/a", true))
        assertEquals(Tab.SPAM, Classify.tab("+639171234567", "Your bank account will be locked today. Confirm: bank-verify.top/login", false))
        assertEquals(Tab.SPAM, Classify.tab("09170000001", "You won! Claim your prize: http://win.xyz/1", false))
        assertEquals(Tab.OTP, Classify.tab("MyBank", "Your OTP is 123456", false))
        assertEquals(Tab.BANKS, Classify.tab("BDO", "You received PHP 1,500.00", false))
        assertEquals(Tab.PROMOS, Classify.tab("8080", "Promo: 5 GB valid until Friday", false))
        assertEquals(Tab.PERSONAL, Classify.tab("NDRRMC", "Heavy rain warning today, see pagasa.dost.gov.ph", false))
        assertEquals(Classify.key("+63 917 123 4567"), Classify.key("09171234567"))
    }

    private fun out(f: ByteArrayOutputStream.() -> Unit) = ByteArrayOutputStream().apply(f).toByteArray()
    private fun ByteArrayOutputStream.s(t: String) { write(t.toByteArray()); write(0) }

    @Test fun mmsWaiting() {
        val from = "+639171234567/TYPE=PLMN".toByteArray()
        val p = MmsPdu.parse(out {
            write(0x8C); write(0x82); write(0x98); s("T123"); write(0x8D); write(0x92)
            write(0x89); write(from.size + 4); write(0x80); write(from.size + 2); write(0xEA); write(from); write(0)
            write(0x8A); write(0x80); write(0x8E); write(2); write(0x10); write(0)
            write(0x88); write(5); write(0x81); write(3); write(9); write(0x3A); write(0x80)
            write(0x83); s("http://mmsc/abc")
        })
        assertEquals(0x82, p.type); assertEquals("http://mmsc/abc", p.location)
        assertEquals("+639171234567", p.from); assertEquals("T123", String(p.transactionId!!))
    }

    @Test fun mmsMessage() {
        val jpg = ByteArray(300) { (it * 7).toByte() }
        val txt = "Kumusta ☀".toByteArray()
        val h1 = out { write(3); write(0x83); write(0x81); write(0xEA); write(0x8E); s("t.txt") }
        val h2 = out { write(0x9E); write(0xC0); write(0x22); s("<img>"); write(0x8E); s("p.jpg") }
        val p = MmsPdu.parse(out {
            write(0x8C); write(0x84); write(0x8D); write(0x92); write(0x85); write(4); write(0x65); write(0); write(0); write(0)
            write(0x97); s("+639180000000/TYPE=PLMN")
            write(0x84); write(0x1B); write(0xB3); write(0x8A); s("<smil>"); write(0x89); s("application/smil")
            write(2)
            write(h1.size); write(txt.size); write(h1); write(txt)
            write(h2.size); write(0x82); write(0x2C); write(h2); write(jpg)
        })
        assertEquals(0x84, p.type); assertEquals(0x65000000L, p.date); assertEquals(listOf("+639180000000"), p.to)
        assertEquals(2, p.parts.size)
        assertEquals("text/plain", p.parts[0].type); assertEquals("Kumusta ☀", p.parts[0].text())
        assertEquals("image/jpeg", p.parts[1].type); assertEquals("p.jpg", p.parts[1].name)
        assertArrayEquals(jpg, p.parts[1].data)
    }

    @Test fun badPacketsFailCleanly() {
        val r = java.util.Random(1)
        repeat(20000) {
            val b = ByteArray(r.nextInt(60)).also { r.nextBytes(it) }
            try { MmsPdu.parse(b) } catch (e: IllegalArgumentException) { } catch (e: IllegalStateException) { }
        }
    }
}
