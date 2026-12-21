package com.nodedev.textee

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.BlockedNumberContract
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

const val TAG = "TEXTEE"

data class Person(val name: String, val photo: String?)
data class Sim(val id: Int, val label: String)
data class Convo(
    val thread: Long, val address: String, val person: Person?, val snippet: String, val date: Long,
    val unread: Int, val outgoing: Boolean, val failed: Boolean, val tab: Tab, val code: String?
) { val title get() = person?.name ?: address.ifBlank { "Unknown" } }

data class Msg(
    val id: Long, val mms: Boolean, val address: String, val body: String, val date: Long, val out: Boolean,
    val state: State, val sub: Int, val images: List<Uri> = emptyList(), val otherFiles: Int = 0
) { val key get() = (if (mms) "m" else "s") + id
    enum class State { NONE, SENDING, SENT, DELIVERED, FAILED } }

/** Everything that touches the phone's message storage. Call from a background thread. */
object Sms {
    /** One lane for incoming and outgoing work, so texts keep their order. */
    val lane = Executors.newSingleThreadExecutor()!!
    private val people = ConcurrentHashMap<String, Person>()
    private val nobody = Person("", null)

    fun isDefault(c: Context) = Telephony.Sms.getDefaultSmsPackage(c) == c.packageName
    fun prefs(c: Context) = c.getSharedPreferences("textee", Context.MODE_PRIVATE)!!

    fun askDefault(c: Context): Intent {
        val old = Telephony.Sms.getDefaultSmsPackage(c)
        if (old != null && old != c.packageName) prefs(c).edit().putString("oldApp", old).apply()
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = c.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_SMS)) return rm.createRequestRoleIntent(RoleManager.ROLE_SMS)
        }
        return Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, c.packageName)
    }

    // ---- people ----
    fun forgetPeople() = people.clear()

    fun person(c: Context, address: String): Person? {
        if (address.isBlank()) return null
        val hit = people[address] ?: lookUp(c, address).also { people[address] = it ?: nobody }
        return if (hit == null || hit === nobody) null else hit
    }

    private fun lookUp(c: Context, address: String): Person? {
        if (address.any { it.isLetter() }) return null
        return try {
            c.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null
            )?.use { if (it.moveToFirst()) it.getString(0)?.let { n -> Person(n, it.getString(1)) } else null }
        } catch (e: SecurityException) { null }
    }

    fun findPeople(c: Context, q: String): List<Pair<String, String>> = try {
        val p = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val uri = if (q.isBlank()) p else Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(q))
        val out = LinkedHashMap<String, Pair<String, String>>()
        c.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)?.use {
            while (it.moveToNext() && out.size < 60) {
                val n = it.getString(1) ?: continue
                out.putIfAbsent(Classify.key(n), (it.getString(0) ?: n) to n)
            }
        }
        out.values.toList()
    } catch (e: SecurityException) { emptyList() }

    // ---- sorting ----
    private fun choice(c: Context, address: String) = prefs(c).getString("tab:" + Classify.key(address), null)
    fun setSpam(c: Context, address: String, spam: Boolean) =
        prefs(c).edit().putString("tab:" + Classify.key(address), if (spam) "spam" else "ok").apply()

    fun tabFor(c: Context, address: String, body: String): Tab {
        val known = person(c, address) != null
        return when (choice(c, address)) {
            "spam" -> Tab.SPAM
            "ok" -> Classify.tab(address, body, known).let { if (it == Tab.SPAM) Tab.PERSONAL else it }
            else -> Classify.tab(address, body, known)
        }
    }

    fun scamReasons(c: Context, address: String, body: String): List<String> =
        if (choice(c, address) == "ok") emptyList() else Classify.scamReasons(address, body, person(c, address) != null)

    // ---- reading ----
    private class Acc(val thread: Long, var address: String, var body: String, var date: Long, var type: Int, var lastIn: String?, var unread: Int)

    fun conversations(c: Context): List<Convo> {
        val map = HashMap<Long, Acc>()
        c.contentResolver.query(
            Telephony.Sms.CONTENT_URI, arrayOf("thread_id", "address", "body", "date", "read", "type"), null, null, "date DESC"
        )?.use {
            while (it.moveToNext()) {
                val type = it.getInt(5)
                if (type == Telephony.Sms.MESSAGE_TYPE_DRAFT) continue
                val t = it.getLong(0)
                val a = map.getOrPut(t) { Acc(t, it.getString(1) ?: "", it.getString(2) ?: "", it.getLong(3), type, null, 0) }
                if (a.address.isBlank()) a.address = it.getString(1) ?: ""
                if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) {
                    if (a.lastIn == null) a.lastIn = it.getString(2) ?: ""
                    if (it.getInt(4) == 0) a.unread++
                }
            }
        }
        val seen = HashSet<Long>()
        c.contentResolver.query(
            Telephony.Mms.CONTENT_URI, arrayOf("_id", "thread_id", "date", "read", "msg_box"), "m_type IN (128,132) AND msg_box <> 3", null, "date DESC"
        )?.use {
            while (it.moveToNext()) {
                val id = it.getLong(0); val t = it.getLong(1); val date = it.getLong(2) * 1000; val box = it.getInt(4)
                if (seen.add(t)) {
                    val a = map[t]
                    if (a == null || date > a.date) {
                        val text = mmsParts(c, id).let { p -> p.first.ifBlank { if (p.second.isNotEmpty()) "Picture" else "Multimedia message" } }
                        val type = if (box == 1) 1 else 2
                        if (a == null) map[t] = Acc(t, mmsAddress(c, id, box == 1), text, date, type, if (box == 1) text else null, 0)
                        else { a.body = text; a.date = date; a.type = type }
                    }
                }
                if (it.getInt(3) == 0 && box == 1) map[t]?.let { a -> a.unread++ }
            }
        }
        return map.values.sortedByDescending { it.date }.map { a ->
            val p = person(c, a.address)
            Convo(a.thread, a.address, p, a.body, a.date, a.unread, a.type != 1, a.type == Telephony.Sms.MESSAGE_TYPE_FAILED,
                tabFor(c, a.address, a.lastIn ?: ""), a.lastIn?.let(Classify::code))
        }
    }

    fun messages(c: Context, thread: Long): List<Msg> {
        val out = ArrayList<Msg>()
        c.contentResolver.query(
            Telephony.Sms.CONTENT_URI, arrayOf("_id", "address", "body", "date", "type", "status", "sub_id"), "thread_id=?", arrayOf("$thread"), "date DESC"
        )?.use {
            while (it.moveToNext() && out.size < 3000) {
                val type = it.getInt(4)
                if (type == Telephony.Sms.MESSAGE_TYPE_DRAFT) continue
                val state = when (type) {
                    Telephony.Sms.MESSAGE_TYPE_INBOX -> Msg.State.NONE
                    Telephony.Sms.MESSAGE_TYPE_FAILED -> Msg.State.FAILED
                    Telephony.Sms.MESSAGE_TYPE_OUTBOX, Telephony.Sms.MESSAGE_TYPE_QUEUED -> Msg.State.SENDING
                    else -> if (it.getInt(5) == Telephony.Sms.STATUS_COMPLETE) Msg.State.DELIVERED else Msg.State.SENT
                }
                out += Msg(it.getLong(0), false, it.getString(1) ?: "", it.getString(2) ?: "", it.getLong(3), type != 1, state, it.getInt(6))
            }
        }
        c.contentResolver.query(
            Telephony.Mms.CONTENT_URI, arrayOf("_id", "date", "msg_box", "sub_id"), "thread_id=? AND m_type IN (128,132) AND msg_box <> 3", arrayOf("$thread"), "date DESC"
        )?.use {
            while (it.moveToNext()) {
                val id = it.getLong(0); val incoming = it.getInt(2) == 1
                val (text, images, other) = mmsParts(c, id)
                out += Msg(id, true, mmsAddress(c, id, incoming), text, it.getLong(1) * 1000, !incoming,
                    if (incoming) Msg.State.NONE else Msg.State.SENT, it.getInt(3), images, other)
            }
        }
        out.sortBy { it.date }
        return out
    }

    private fun mmsParts(c: Context, id: Long): Triple<String, List<Uri>, Int> {
        val text = StringBuilder(); val images = ArrayList<Uri>(); var other = 0
        c.contentResolver.query(Uri.parse("content://mms/$id/part"), arrayOf("_id", "ct", "text"), null, null, null)?.use {
            while (it.moveToNext()) {
                val ct = it.getString(1) ?: ""
                when {
                    ct == "text/plain" -> { if (text.isNotEmpty()) text.append('\n'); text.append(it.getString(2) ?: "") }
                    ct.startsWith("image/") -> images += Uri.parse("content://mms/part/${it.getLong(0)}")
                    ct != "application/smil" -> other++
                }
            }
        }
        return Triple(text.toString(), images, other)
    }

    private fun mmsAddress(c: Context, id: Long, incoming: Boolean): String =
        c.contentResolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address"), "type=?", arrayOf(if (incoming) "137" else "151"), null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.takeIf { it != "insert-address-token" } ?: ""

    fun search(c: Context, q: String): Set<Long> {
        val out = HashSet<Long>()
        val safe = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        c.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf("thread_id"), "body LIKE ? ESCAPE '\\'", arrayOf("%$safe%"), null)?.use { while (it.moveToNext()) out += it.getLong(0) }
        return out
    }

    // ---- changing ----
    fun markRead(c: Context, thread: Long) {
        if (!isDefault(c)) return
        val v = ContentValues().apply { put("read", 1); put("seen", 1) }
        c.contentResolver.update(Telephony.Sms.CONTENT_URI, v, "thread_id=? AND read=0", arrayOf("$thread"))
        c.contentResolver.update(Telephony.Mms.CONTENT_URI, v, "thread_id=? AND read=0", arrayOf("$thread"))
        Notify.cancel(c, thread)
    }

    fun delete(c: Context, m: Msg) {
        c.contentResolver.delete(ContentUris.withAppendedId(if (m.mms) Telephony.Mms.CONTENT_URI else Telephony.Sms.CONTENT_URI, m.id), null, null)
    }

    fun deleteThread(c: Context, thread: Long) {
        c.contentResolver.delete(ContentUris.withAppendedId(Telephony.Threads.CONTENT_URI, thread), null, null)
        Notify.cancel(c, thread)
    }

    /** Blocks in Android's own list. Names such as "PROMO" cannot go there, so those go to Spam instead. */
    fun block(c: Context, address: String) {
        setSpam(c, address, true)
        if (address.none { it.isLetter() }) try {
            c.contentResolver.insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                ContentValues().apply { put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, address) })
        } catch (e: Exception) { Log.w(TAG, "block", e) }
    }

    fun saveIncoming(c: Context, address: String, body: String, sentAt: Long, sub: Int): Long {
        val thread = Telephony.Threads.getOrCreateThreadId(c, address)
        c.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, ContentValues().apply {
            put("address", address); put("body", body); put("date", System.currentTimeMillis()); put("date_sent", sentAt)
            put("read", 0); put("seen", 0); put("sub_id", sub); put("thread_id", thread)
        }) ?: throw IllegalStateException("message storage refused the text")
        return thread
    }

    // ---- SIM cards ----
    @SuppressLint("MissingPermission")
    fun sims(c: Context): List<Sim> = try {
        c.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
            .sortedBy { it.simSlotIndex }.map { Sim(it.subscriptionId, "SIM ${it.simSlotIndex + 1}") }
    } catch (e: SecurityException) { emptyList() }

    @Suppress("DEPRECATION")
    fun manager(c: Context, sub: Int): SmsManager {
        val ok = sub >= 0
        return if (Build.VERSION.SDK_INT >= 31) c.getSystemService(SmsManager::class.java).let { if (ok) it.createForSubscriptionId(sub) else it }
        else if (ok) SmsManager.getSmsManagerForSubscriptionId(sub) else SmsManager.getDefault()
    }

    fun defaultSub(): Int = SubscriptionManager.getDefaultSmsSubscriptionId()

    // ---- sending ----
    fun send(c: Context, address: String, body: String, sub: Int) {
        val uri = c.contentResolver.insert(Telephony.Sms.Outbox.CONTENT_URI, ContentValues().apply {
            put("address", address); put("body", body); put("date", System.currentTimeMillis())
            put("read", 1); put("seen", 1); put("sub_id", sub); put("status", Telephony.Sms.STATUS_PENDING)
            put("thread_id", Telephony.Threads.getOrCreateThreadId(c, address))
        }) ?: throw IllegalStateException("message storage refused the text")
        dispatch(c, uri, address, body, sub)
    }

    fun retry(c: Context, m: Msg, sub: Int) {
        val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, m.id)
        c.contentResolver.update(uri, ContentValues().apply { put("type", Telephony.Sms.MESSAGE_TYPE_OUTBOX); put("date", System.currentTimeMillis()); put("sub_id", sub) }, null, null)
        dispatch(c, uri, m.address, m.body, sub)
    }

    private fun dispatch(c: Context, uri: Uri, address: String, body: String, sub: Int) {
        try {
            val sms = manager(c, sub)
            val parts = sms.divideMessage(body)
            val n = parts.size
            fun pi(action: String, i: Int, mutable: Boolean) = PendingIntent.getBroadcast(
                c, i, Intent(c, SendStatusReceiver::class.java).setAction(action).setData(uri).putExtra("last", i == n - 1),
                PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0) else PendingIntent.FLAG_IMMUTABLE
            )
            sms.sendMultipartTextMessage(
                address, null, parts,
                ArrayList(List(n) { pi(SendStatusReceiver.SENT, it, false) }),
                ArrayList(List(n) { pi(SendStatusReceiver.DELIVERED, it, true) })
            )
        } catch (e: Exception) {
            Log.e(TAG, "send", e)
            c.contentResolver.update(uri, ContentValues().apply { put("type", Telephony.Sms.MESSAGE_TYPE_FAILED) }, null, null)
        }
    }

    // ---- picture messages ----
    private fun mmsFile(c: Context, name: String) = File(File(c.filesDir, "mms").apply { mkdirs() }, name)
    private fun fileUri(c: Context, f: File): Uri = androidx.core.content.FileProvider.getUriForFile(c, "com.nodedev.textee.files", f)

    fun mmsWaiting(c: Context, push: ByteArray, sub: Int) {
        val p = MmsPdu.parse(push)
        val url = p.location
        if (p.type != MmsPdu.NOTIFICATION || url == null) return
        val tid = p.transactionId?.let { String(it, Charsets.ISO_8859_1) } ?: ""
        val id = Integer.toHexString((url + tid).hashCode())
        val prefs = prefs(c)
        if (prefs.contains("mms:$id") || prefs.getStringSet("mmsDone", emptySet())!!.contains(id)) return
        // Remembered until it is safely saved, so a bad signal never loses a picture message.
        prefs.edit().putString("mms:$id", listOf(url, tid, "$sub", p.from ?: "", "0").joinToString("\n")).commit()
        downloadMms(c, id)
    }

    fun retryWaitingMms(c: Context) {
        if (isDefault(c)) prefs(c).all.keys.filter { it.startsWith("mms:") }.forEach { downloadMms(c, it.removePrefix("mms:")) }
    }

    private fun downloadMms(c: Context, id: String) {
        val job = prefs(c).getString("mms:$id", null)?.split("\n") ?: return
        val f = mmsFile(c, "$id.pdu"); f.writeBytes(ByteArray(0))
        val uri = fileUri(c, f)
        c.grantUriPermission("com.android.phone", uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val done = PendingIntent.getBroadcast(c, 0, Intent(c, MmsDownloadedReceiver::class.java).setAction("done").setData(Uri.parse("textee-mms:$id")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try { manager(c, job[2].toInt()).downloadMultimediaMessage(c, job[0], uri, null, done) }
        catch (e: Exception) { Log.e(TAG, "mms download", e) }
    }

    fun mmsDownloaded(c: Context, id: String, ok: Boolean) {
        val prefs = prefs(c)
        val job = prefs.getString("mms:$id", null)?.split("\n") ?: return
        val f = mmsFile(c, "$id.pdu")
        val m = if (ok && f.length() > 0) try { MmsPdu.parse(f.readBytes()) } catch (e: Exception) { Log.e(TAG, "mms read", e); null } else null
        if (m == null || m.type != MmsPdu.RETRIEVED) {
            val tries = job[4].toInt() + 1
            prefs.edit().putString("mms:$id", (job.take(4) + "$tries").joinToString("\n")).commit()
            if (tries < 3) { Thread.sleep(4000); downloadMms(c, id) } else Notify.mmsFailed(c, job[3], id)
            return
        }
        val sub = job[2].toInt()
        val from = m.from ?: job[3].ifBlank { "Unknown" }
        val thread = saveMms(c, m, from, job[1], sub)
        val done = prefs.getStringSet("mmsDone", emptySet())!!.toList().takeLast(200) + id
        prefs.edit().remove("mms:$id").putStringSet("mmsDone", done.toSet()).commit()
        f.delete()
        if (job[1].isNotEmpty()) try {
            val r = mmsFile(c, "$id.ack"); r.writeBytes(MmsPdu.received(job[1].toByteArray(Charsets.ISO_8859_1)))
            val u = fileUri(c, r)
            c.grantUriPermission("com.android.phone", u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            manager(c, sub).sendMultimediaMessage(c, u, null, null, null)
        } catch (e: Exception) { Log.w(TAG, "mms ack", e) }
        val text = m.parts.filter { it.type == "text/plain" }.joinToString("\n") { it.text() }
        Notify.message(c, thread, from, text.ifBlank { "Sent you a picture" })
    }

    private fun saveMms(c: Context, m: MmsPacket, from: String, tid: String, sub: Int): Long {
        val r = c.contentResolver
        val thread = Telephony.Threads.getOrCreateThreadId(c, from)
        val uri = r.insert(Telephony.Mms.Inbox.CONTENT_URI, ContentValues().apply {
            put("thread_id", thread); put("date", System.currentTimeMillis() / 1000); if (m.date > 0) put("date_sent", m.date)
            put("msg_box", 1); put("read", 0); put("seen", 0); put("m_type", 132); put("v", 18); put("sub_id", sub)
            put("ct_t", "application/vnd.wap.multipart.related"); put("tr_id", tid); m.messageId?.let { put("m_id", it) }
            m.subject?.let { put("sub", it); put("sub_cs", 106) }
        }) ?: throw IllegalStateException("message storage refused the picture message")
        val id = ContentUris.parseId(uri)
        m.parts.forEachIndexed { i, p ->
            val text = p.type == "text/plain" || p.type == "application/smil"
            val part = r.insert(Uri.parse("content://mms/$id/part"), ContentValues().apply {
                put("mid", id); put("seq", i); put("ct", p.type); put("name", p.name ?: "part$i"); put("cl", p.name ?: "part$i")
                if (text) { put("chset", 106); put("text", p.text()) }
            })
            if (!text && part != null) r.openOutputStream(part)?.use { it.write(p.data) }
        }
        (listOf(from to 137) + m.to.map { it to 151 }).forEach { (a, t) ->
            r.insert(Uri.parse("content://mms/$id/addr"), ContentValues().apply { put("address", a); put("type", t); put("charset", 106); put("msg_id", id) })
        }
        return thread
    }
}
