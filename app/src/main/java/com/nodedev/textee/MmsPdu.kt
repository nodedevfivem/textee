package com.nodedev.textee

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/** Reads the two MMS packets a phone receives: "a message is waiting" and the message itself. Pure Kotlin. */
class MmsPart(val type: String, val name: String?, val charset: Int, val data: ByteArray) {
    fun text(): String = String(data, MmsPdu.charset(charset))
}

class MmsPacket {
    var type = 0
    var transactionId: ByteArray? = null
    var messageId: String? = null
    var location: String? = null
    var from: String? = null
    var subject: String? = null
    var date = 0L
    val to = mutableListOf<String>()
    val parts = mutableListOf<MmsPart>()
}

object MmsPdu {
    const val NOTIFICATION = 0x82
    const val RETRIEVED = 0x84

    fun charset(mib: Int): Charset = when (mib) {
        3 -> Charsets.US_ASCII
        4 -> Charsets.ISO_8859_1
        1000, 1015 -> Charsets.UTF_16
        1013 -> Charsets.UTF_16BE
        1014 -> Charsets.UTF_16LE
        else -> Charsets.UTF_8
    }

    private val media = mapOf(
        0x02 to "text/html", 0x03 to "text/plain", 0x06 to "text/x-vcalendar", 0x07 to "text/x-vcard",
        0x1D to "image/gif", 0x1E to "image/jpeg", 0x1F to "image/tiff", 0x20 to "image/png", 0x21 to "image/vnd.wap.wbmp",
        0x23 to "application/vnd.wap.multipart.mixed", 0x26 to "application/vnd.wap.multipart.alternative",
        0x33 to "application/vnd.wap.multipart.related"
    )

    private class In(val b: ByteArray, var p: Int = 0, val end: Int = b.size) {
        fun more() = p < end
        fun peek() = if (p < end) b[p].toInt() and 0xFF else throw IllegalArgumentException("short packet")
        fun u8(): Int { val v = peek(); p++; return v }
        fun uintvar(): Int { var v = 0; var n = 0; while (true) { val x = u8(); v = (v shl 7) or (x and 0x7F); if (x < 0x80) return v; require(++n < 5) } }
        fun textBytes(): ByteArray { val s = p; while (peek() != 0) p++; val r = b.copyOfRange(s, p); p++; return r }
        fun text(): String { var t = textBytes(); if (t.isNotEmpty() && (t[0].toInt() == 0x7F || t[0].toInt() == 0x22)) t = t.copyOfRange(1, t.size); return String(t, Charsets.UTF_8) }
        fun length(): Int = if (peek() == 31) { p++; uintvar() } else u8()
        fun sub(n: Int): In { require(n >= 0 && n <= end - p) { "bad length" }; val r = In(b, p, p + n); p += n; return r }
        fun bytes(n: Int): ByteArray { val s = sub(n); return b.copyOfRange(s.p, s.end) }
        fun longInt(): Long { val n = u8(); require(n in 1..8); var v = 0L; repeat(n) { v = (v shl 8) or u8().toLong() }; return v }
        fun anInt(): Int = if (peek() >= 0x80) u8() and 0x7F else longInt().toInt()
        fun skipValue() { val x = peek(); when { x <= 31 -> { val n = length(); sub(n) }; x < 0x80 -> textBytes(); else -> p++ } }
        fun encoded(): String {
            if (peek() > 31) return text()
            val s = sub(length()); val cs = s.anInt()
            if (s.more() && s.peek() == 0x7F) s.p++
            var e = s.end; val cset = charset(cs)
            val wide = cset.name().startsWith("UTF-16")
            if (wide) { if (e - s.p >= 2 && (e - s.p) % 2 == 0 && b[e - 1].toInt() == 0 && b[e - 2].toInt() == 0) e -= 2 } else if (e > s.p && b[e - 1].toInt() == 0) e--
            return String(b, s.p, e - s.p, cset)
        }
    }

    private class CType(val type: String, val name: String?, val charset: Int)

    private fun contentType(i: In): CType {
        fun known(v: Int) = media[v] ?: "application/octet-stream"
        val x = i.peek()
        if (x >= 0x80) return CType(known(i.u8() and 0x7F), null, 106)
        if (x > 31) return CType(i.text().lowercase(), null, 106)
        val s = i.sub(i.length())
        val t = if (s.peek() in 32..0x7F) s.text().lowercase() else known(s.anInt())
        var name: String? = null
        var cs = 106
        while (s.more()) {
            when (val k = s.peek()) {
                0x81 -> { s.p++; if (s.peek() in 32..0x7F) s.text() else cs = s.anInt() }
                0x85, 0x97 -> { s.p++; if (s.peek() in 32..0x7F) name = s.text() else s.skipValue() }
                else -> { if (k >= 0x80) s.p++ else s.textBytes(); if (s.more()) s.skipValue() }
            }
        }
        return CType(t, name, cs)
    }

    private fun address(raw: String) = raw.substringBefore("/TYPE=").trim()

    fun parse(b: ByteArray): MmsPacket {
        val i = In(b)
        val m = MmsPacket()
        while (i.more()) {
            val h = i.peek()
            if (h < 0x80) { i.textBytes(); i.textBytes(); continue }
            i.p++
            when (h) {
                0x8C -> m.type = i.u8()
                0x98 -> m.transactionId = i.textBytes()
                0x8B -> m.messageId = i.text()
                0x83 -> m.location = i.text()
                0x85 -> m.date = i.longInt()
                0x96 -> m.subject = i.encoded()
                0x97, 0x82 -> m.to += address(i.encoded())
                0x89 -> { val s = i.sub(i.length()); if (s.more() && s.u8() == 0x80) m.from = address(s.encoded()) }
                0x84 -> {
                    contentType(i)
                    val n = i.uintvar()
                    for (k in 0 until n) {
                        val hl = i.uintvar(); val dl = i.uintvar()
                        val hs = i.sub(hl)
                        val ct = contentType(hs)
                        var name = ct.name
                        while (hs.more()) {
                            val f = hs.peek()
                            if (f < 0x80) { hs.textBytes(); hs.textBytes(); continue }
                            hs.p++
                            if (f == 0x8E) { val v = hs.text(); if (name == null) name = v } else hs.skipValue()
                        }
                        m.parts += MmsPart(ct.type, name, ct.charset, i.bytes(dl))
                    }
                    return m
                }
                else -> i.skipValue()
            }
        }
        return m
    }

    /** Tells the network the picture message arrived, so it does not send it again. */
    fun received(transactionId: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(0x8C); write(0x83)
        write(0x98); write(transactionId); write(0)
        write(0x8D); write(0x92)
        write(0x95); write(0x81)
    }.toByteArray()
}
