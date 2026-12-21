package com.nodedev.textee

import android.app.Activity
import android.app.Application
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.provider.Telephony
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import android.util.Log
import android.widget.Toast
import androidx.core.app.RemoteInput

class App : Application() {
    override fun onCreate() { super.onCreate(); Notify.channels(this) }
}

/** Runs storage work off the main thread while Android keeps the app awake. */
private fun BroadcastReceiver.work(what: String, f: () -> Unit) {
    val p = goAsync()
    Sms.lane.execute { try { f() } catch (e: Exception) { Log.e(TAG, what, e) } finally { p.finish() } }
}

private fun subOf(i: Intent) = i.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, i.getIntExtra("subscription", -1))

/** Android calls this, and only this app, for each new text once TEXTEE is the default. */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(i)?.filterNotNull().orEmpty()
        if (parts.isEmpty()) return
        val app = c.applicationContext
        work("incoming text") {
            val from = parts[0].displayOriginatingAddress ?: "Unknown"
            val body = parts.joinToString("") { it.displayMessageBody ?: "" }
            val thread = Sms.saveIncoming(app, from, body, parts[0].timestampMillis, subOf(i))
            Notify.message(app, thread, from, body)
        }
    }
}

class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val push = i.getByteArrayExtra("data") ?: return
        val app = c.applicationContext
        work("incoming picture") { Sms.mmsWaiting(app, push, subOf(i)) }
    }
}

class MmsDownloadedReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.data?.schemeSpecificPart ?: return
        val app = c.applicationContext
        if (i.action == "retry") { work("picture retry") { Sms.retryWaitingMms(app) }; return }
        val ok = resultCode == Activity.RESULT_OK
        work("picture") { Sms.mmsDownloaded(app, id, ok) }
    }
}

class SendStatusReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val uri = i.data ?: return
        val app = c.applicationContext
        val r = app.contentResolver
        if (i.action == SENT) {
            val ok = resultCode == Activity.RESULT_OK
            val last = i.getBooleanExtra("last", true)
            work("send result") {
                if (!ok) {
                    r.update(uri, ContentValues().apply { put("type", Telephony.Sms.MESSAGE_TYPE_FAILED) }, null, null)
                    r.query(uri, arrayOf("thread_id", "address"), null, null, null)?.use { if (it.moveToFirst()) Notify.sendFailed(app, it.getLong(0), it.getString(1) ?: "") }
                } else if (last) {
                    // Only move on from "sending": an earlier part may already have failed.
                    r.update(uri, ContentValues().apply { put("type", Telephony.Sms.MESSAGE_TYPE_SENT) }, "type=${Telephony.Sms.MESSAGE_TYPE_OUTBOX}", null)
                }
            }
        } else if (i.action == DELIVERED) {
            val pdu = i.getByteArrayExtra("pdu") ?: return
            val status = SmsMessage.createFromPdu(pdu, i.getStringExtra("format"))?.status ?: return
            if (status == 0 && i.getBooleanExtra("last", true)) work("delivery") {
                r.update(uri, ContentValues().apply { put("status", Telephony.Sms.STATUS_COMPLETE) }, null, null)
            }
        }
    }
    companion object { const val SENT = "sent"; const val DELIVERED = "delivered" }
}

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext
        val thread = i.getLongExtra("thread", -1)
        when (i.action) {
            READ -> work("mark read") { Sms.markRead(app, thread) }
            COPY -> {
                val code = i.getStringExtra("code") ?: return
                app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Code", code))
                Toast.makeText(app, "Code copied", Toast.LENGTH_SHORT).show()
                work("mark read") { Sms.markRead(app, thread) }
            }
            REPLY -> {
                val text = RemoteInput.getResultsFromIntent(i)?.getCharSequence("text")?.toString()?.trim().orEmpty()
                val to = i.getStringExtra("address") ?: return
                if (text.isNotEmpty()) work("reply") { Sms.send(app, to, text, Sms.defaultSub()); Sms.markRead(app, thread) }
            }
        }
    }
    companion object { const val READ = "read"; const val COPY = "copy"; const val REPLY = "reply" }
}

/** "Reply with message" when you decline a call. Android requires this for a default texting app. */
class QuickResponseService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val to = i?.data?.schemeSpecificPart?.substringBefore('?')
        val text = i?.getStringExtra(Intent.EXTRA_TEXT)
        if (to.isNullOrBlank() || text.isNullOrBlank()) { stopSelf(startId); return START_NOT_STICKY }
        Sms.lane.execute {
            try { to.split(',', ';').filter { it.isNotBlank() }.forEach { Sms.send(this, it.trim(), text, Sms.defaultSub()) } }
            catch (e: Exception) { Log.e(TAG, "quick response", e) } finally { stopSelf(startId) }
        }
        return START_NOT_STICKY
    }
}
